#!/usr/bin/env python3
"""
BaKaBooru v1 (_data) -> v2 (data) 独立迁移脚本（零第三方 Python 依赖）

功能说明：
1. 仅迁移图片基础元数据（标题、文件名、格式、大小、宽高、哈希、查看次数、创建时间）与原图文件（不迁移旧缩略图）；
2. 彻底放弃旧版本计算数据（旧向量、旧 AI 标签、旧任务队列）；
3. 支持断点续传与幂等重跑（已存在的哈希与对象自动跳过），支持 --limit N 先小批量试跑；
4. 迁移完成后，可在 v2「模型与计算」页面按需点击「补全缺失」重新计算 SigLIP 2 向量与 CL Tagger v2 标签。

使用方式（先启动并完成 v2 首次初始化后再执行）：
    python scripts/migrate_from_v1.py
    python scripts/migrate_from_v1.py --limit 100   # 先试跑 100 张验证
"""

from __future__ import annotations

import argparse
import concurrent.futures
import csv
import datetime as dt
import hashlib
import hmac
import io
import mimetypes
import os
import subprocess
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

V1_PG_CONTAINER = "bakabooru-migrate-v1-postgres"
V1_MINIO_CONTAINER = "bakabooru-migrate-v1-minio"
V2_MINIO_PROXY_CONTAINER = "bakabooru-migrate-v2-minio-proxy"

V1_MINIO_HOST_PORT = 19100
V2_MINIO_HOST_PORT = 19101


# ---------------------------------------------------------------------------
# Helpers: .env parsing & subprocess
# ---------------------------------------------------------------------------

def parse_env_file(path: Path) -> dict[str, str]:
    result: dict[str, str] = {}
    if not path.is_file():
        return result
    for raw in path.read_text(encoding="utf-8", errors="ignore").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        result[k.strip()] = v.strip().strip('"').strip("'")
    return result


def run_cmd(cmd: list[str], *, check: bool = True, input_bytes: bytes | None = None) -> subprocess.CompletedProcess:
    return subprocess.run(
        cmd,
        input=input_bytes,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        check=check,
    )


def docker_rm_force(name: str) -> None:
    subprocess.run(["docker", "rm", "-f", name], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def wait_for_pg(container: str, user: str, db: str, timeout_s: int = 60) -> None:
    deadline = time.time() + timeout_s
    while time.time() < deadline:
        proc = subprocess.run(
            ["docker", "exec", container, "pg_isready", "-U", user, "-d", db],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        if proc.returncode == 0:
            return
        time.sleep(1)
    raise RuntimeError(f"等待 PostgreSQL 容器 {container} 就绪超时")


def wait_for_http(url: str, timeout_s: int = 45) -> None:
    deadline = time.time() + timeout_s
    while time.time() < deadline:
        try:
            with urllib.request.urlopen(url, timeout=2) as resp:
                if resp.status < 500:
                    return
        except urllib.error.HTTPError as err:
            if err.code < 500:
                return
        except Exception:
            pass
        time.sleep(0.8)
    raise RuntimeError(f"等待 HTTP 服务 {url} 就绪超时")


# ---------------------------------------------------------------------------
# Pure-stdlib AWS SigV4 S3 client (compatible with MinIO)
# ---------------------------------------------------------------------------

class SimpleS3Client:
    def __init__(self, endpoint: str, access_key: str, secret_key: str, region: str = "us-east-1"):
        parsed = urllib.parse.urlparse(endpoint.rstrip("/"))
        self.scheme = parsed.scheme or "http"
        self.host = parsed.netloc
        self.base_url = f"{self.scheme}://{self.host}"
        self.access_key = access_key
        self.secret_key = secret_key
        self.region = region or "us-east-1"

    def _sign(self, key: bytes, msg: str) -> bytes:
        return hmac.new(key, msg.encode("utf-8"), hashlib.sha256).digest()

    def _signature_key(self, date_stamp: str) -> bytes:
        k_date = self._sign(("AWS4" + self.secret_key).encode("utf-8"), date_stamp)
        k_region = self._sign(k_date, self.region)
        k_service = self._sign(k_region, "s3")
        return self._sign(k_service, "aws4_request")

    def _request(
        self,
        method: str,
        bucket: str,
        key: str,
        body: bytes = b"",
        content_type: str | None = None,
    ) -> tuple[int, dict[str, str], bytes]:
        canonical_uri = "/" + urllib.parse.quote(f"{bucket}/{key.lstrip('/')}", safe="/")
        now = dt.datetime.now(dt.timezone.utc)
        amz_date = now.strftime("%Y%m%dT%H%M%SZ")
        date_stamp = now.strftime("%Y%m%d")
        payload_hash = hashlib.sha256(body).hexdigest()

        headers = {
            "host": self.host,
            "x-amz-content-sha256": payload_hash,
            "x-amz-date": amz_date,
        }
        if content_type:
            headers["content-type"] = content_type

        sorted_keys = sorted(headers.keys())
        canonical_headers = "".join(f"{k}:{headers[k]}\n" for k in sorted_keys)
        signed_headers = ";".join(sorted_keys)

        canonical_request = "\n".join([
            method,
            canonical_uri,
            "",
            canonical_headers,
            signed_headers,
            payload_hash,
        ])
        credential_scope = f"{date_stamp}/{self.region}/s3/aws4_request"
        string_to_sign = "\n".join([
            "AWS4-HMAC-SHA256",
            amz_date,
            credential_scope,
            hashlib.sha256(canonical_request.encode("utf-8")).hexdigest(),
        ])
        signature = hmac.new(
            self._signature_key(date_stamp),
            string_to_sign.encode("utf-8"),
            hashlib.sha256,
        ).hexdigest()

        req_headers = {
            "Host": self.host,
            "x-amz-date": amz_date,
            "x-amz-content-sha256": payload_hash,
            "Authorization": (
                f"AWS4-HMAC-SHA256 Credential={self.access_key}/{credential_scope}, "
                f"SignedHeaders={signed_headers}, Signature={signature}"
            ),
        }
        if content_type:
            req_headers["Content-Type"] = content_type

        req = urllib.request.Request(
            f"{self.base_url}{canonical_uri}",
            data=body if method == "PUT" else None,
            headers=req_headers,
            method=method,
        )
        try:
            with urllib.request.urlopen(req, timeout=60) as resp:
                resp_headers = {k.lower(): v for k, v in resp.headers.items()}
                return resp.status, resp_headers, resp.read()
        except urllib.error.HTTPError as err:
            return err.code, {}, err.read()

    def exists(self, bucket: str, key: str) -> bool:
        status, _, _ = self._request("HEAD", bucket, key)
        return status == 200

    def get(self, bucket: str, key: str) -> tuple[bytes, str] | None:
        status, headers, data = self._request("GET", bucket, key)
        if status == 200:
            return data, headers.get("content-type", "application/octet-stream")
        if status == 404:
            return None
        raise RuntimeError(f"S3 GET {bucket}/{key} 失败 (HTTP {status})")

    def put(self, bucket: str, key: str, data: bytes, content_type: str) -> None:
        status, _, resp = self._request("PUT", bucket, key, body=data, content_type=content_type)
        if status not in (200, 201, 204):
            raise RuntimeError(f"S3 PUT {bucket}/{key} 失败 (HTTP {status}): {resp[:200]!r}")


# ---------------------------------------------------------------------------
# PostgreSQL metadata inspection & export/import
# ---------------------------------------------------------------------------

def detect_v1_images_query(pg_container: str, user: str, db: str, include_gif: bool, limit: int | None) -> str:
    proc = run_cmd([
        "docker", "exec", pg_container, "psql", "-U", user, "-d", db, "-t", "-A",
        "-c", "SELECT column_name FROM information_schema.columns WHERE table_schema='public' AND table_name='images';"
    ])
    cols = {c.strip().lower() for c in proc.stdout.decode("utf-8").splitlines() if c.strip()}
    if not cols:
        raise RuntimeError("旧库中未找到 public.images 表，请检查 _data/postgres 与旧库凭据。")

    def pick(candidates: list[str], fallback_sql: str) -> str:
        for c in candidates:
            if c in cols:
                return c
        return fallback_sql

    title_expr = pick(["title", "name"], "COALESCE(file_name, hash)")
    file_name_expr = pick(["file_name", "filename", "original_name"], "hash")
    ext_expr = pick(["extension", "ext"], "'jpg'")
    size_expr = pick(["size", "file_size"], "0")
    width_expr = pick(["width"], "0")
    height_expr = pick(["height"], "0")
    hash_expr = pick(["hash", "sha256", "file_hash"], "NULL")
    view_expr = pick(["view_count", "views"], "0")
    created_expr = pick(["created_at", "create_time"], "CURRENT_TIMESTAMP")
    updated_expr = pick(["updated_at", "update_time"], created_expr)

    where_parts = [f"{hash_expr} IS NOT NULL", f"LENGTH({hash_expr}) >= 16"]
    if not include_gif:
        where_parts.append(f"LOWER(COALESCE({ext_expr}, '')) <> 'gif'")
    if "is_animated" in cols and not include_gif:
        where_parts.append("COALESCE(is_animated, false) = false")

    limit_sql = f" LIMIT {limit}" if limit and limit > 0 else ""

    return (
        "SELECT "
        f"COALESCE(NULLIF(TRIM({title_expr}), ''), {file_name_expr}, {hash_expr}) AS title, "
        f"COALESCE(NULLIF(TRIM({file_name_expr}), ''), {hash_expr} || '.' || COALESCE(NULLIF({ext_expr}, ''), 'jpg')) AS file_name, "
        f"LOWER(COALESCE(NULLIF(TRIM({ext_expr}), ''), 'jpg')) AS extension, "
        f"COALESCE({size_expr}, 0) AS size, "
        f"COALESCE({width_expr}, 0) AS width, "
        f"COALESCE({height_expr}, 0) AS height, "
        f"LOWER(TRIM({hash_expr})) AS hash, "
        f"COALESCE({view_expr}, 0) AS view_count, "
        f"COALESCE({created_expr}, CURRENT_TIMESTAMP) AS created_at, "
        f"COALESCE({updated_expr}, {created_expr}, CURRENT_TIMESTAMP) AS updated_at "
        f"FROM images WHERE {' AND '.join(where_parts)} ORDER BY id ASC{limit_sql}"
    )


def export_v1_images_csv(pg_container: str, user: str, db: str, select_sql: str) -> list[dict[str, str]]:
    copy_sql = f"COPY ({select_sql}) TO STDOUT WITH (FORMAT csv, HEADER true)"
    proc = run_cmd(["docker", "exec", pg_container, "psql", "-U", user, "-d", db, "-c", copy_sql])
    text = proc.stdout.decode("utf-8")
    return list(csv.DictReader(io.StringIO(text)))


def import_rows_to_v2_postgres(project_dir: Path, v2_env: dict[str, str], rows: list[dict[str, str]]) -> int:
    if not rows:
        return 0
    pg_user = v2_env.get("POSTGRES_USER", "bakabooru")
    pg_db = v2_env.get("POSTGRES_DB", "bakabooru")

    buf = io.StringIO()
    fields = ["title", "file_name", "extension", "size", "width", "height", "hash", "view_count", "created_at", "updated_at"]
    writer = csv.DictWriter(buf, fieldnames=fields)
    writer.writeheader()
    for row in rows:
        writer.writerow({k: row[k] for k in fields})
    csv_bytes = buf.getvalue().encode("utf-8")

    # Copy CSV into v2 postgres container temp path and upsert cleanly
    v2_pg_cid = run_cmd(
        ["docker", "compose", "-f", str(project_dir / "docker-compose.yml"), "ps", "-q", "postgres"]
    ).stdout.decode("utf-8").strip()
    if not v2_pg_cid:
        raise RuntimeError("未检测到运行中的 v2 postgres 容器，请先启动 docker compose up -d")

    with tempfile.NamedTemporaryFile(delete=False, suffix=".csv") as tf:
        tf.write(csv_bytes)
        tmp_host_path = Path(tf.name)

    try:
        run_cmd(["docker", "cp", str(tmp_host_path), f"{v2_pg_cid}:/tmp/migrate_v1_images.csv"])
        sql = """
        CREATE TEMP TABLE tmp_v1_images (
            title TEXT,
            file_name TEXT,
            extension TEXT,
            size BIGINT,
            width INTEGER,
            height INTEGER,
            hash TEXT,
            view_count BIGINT,
            created_at TIMESTAMPTZ,
            updated_at TIMESTAMPTZ
        );
        COPY tmp_v1_images FROM '/tmp/migrate_v1_images.csv' WITH (FORMAT csv, HEADER true);
        WITH inserted AS (
            INSERT INTO images (title, file_name, extension, size, width, height, hash, status, view_count, created_at, updated_at)
            SELECT title, file_name, extension, size, width, height, hash, 'NORMAL', view_count, created_at, updated_at
            FROM tmp_v1_images
            ON CONFLICT (hash) DO NOTHING
            RETURNING id
        )
        SELECT COUNT(*) FROM inserted;
        """
        proc = run_cmd(["docker", "exec", v2_pg_cid, "psql", "-U", pg_user, "-d", pg_db, "-t", "-A", "-c", sql])
        lines = [line.strip() for line in proc.stdout.decode("utf-8").splitlines() if line.strip().isdigit()]
        return int(lines[-1]) if lines else 0
    finally:
        tmp_host_path.unlink(missing_ok=True)
        subprocess.run(
            ["docker", "exec", v2_pg_cid, "rm", "-f", "/tmp/migrate_v1_images.csv"],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )


def detect_v2_network(project_dir: Path) -> str:
    cid = run_cmd(
        ["docker", "compose", "-f", str(project_dir / "docker-compose.yml"), "ps", "-q", "minio"]
    ).stdout.decode("utf-8").strip()
    if not cid:
        raise RuntimeError("未检测到运行中的 v2 minio 容器，请先启动 docker compose up -d")
    net = run_cmd([
        "docker", "inspect", "-f", "{{range $k, $v := .NetworkSettings.Networks}}{{$k}}{{end}}", cid
    ]).stdout.decode("utf-8").strip()
    if not net:
        raise RuntimeError("无法获取 v2 Docker 网络名称")
    return net


# ---------------------------------------------------------------------------
# Main migration routine
# ---------------------------------------------------------------------------

def main() -> int:
    parser = argparse.ArgumentParser(description="从旧版本 _data 迁移图片文件与元数据到 BaKaBooru v2")
    parser.add_argument("--old-data", default="./_data", help="旧版本数据目录（默认 ./_data）")
    parser.add_argument("--old-env", default="./.env.bak", help="旧版本环境变量文件（默认 ./.env.bak）")
    parser.add_argument("--new-env", default="./.env", help="新版本环境变量文件（默认 ./.env）")
    parser.add_argument("--workers", type=int, default=12, help="并发拷贝 MinIO 对象的线程数（默认 12）")
    parser.add_argument("--limit", type=int, default=0, help="仅迁移前 N 张图片用于试跑（0 表示全部）")
    parser.add_argument("--include-gif", action="store_true", help="是否包含 GIF 文件（默认跳过）")
    parser.add_argument("--dry-run", action="store_true", help="仅读取旧库统计数量，不写入任何数据")
    args = parser.parse_args()

    project_dir = Path(__file__).resolve().parent.parent
    old_data_dir = (project_dir / args.old_data).resolve()
    old_pg_dir = old_data_dir / "postgres"
    old_minio_dir = old_data_dir / "minio"

    if not old_pg_dir.is_dir() or not old_minio_dir.is_dir():
        print(f"[ERROR] 未找到旧数据子目录：{old_pg_dir} 或 {old_minio_dir}", file=sys.stderr)
        return 1

    old_env = parse_env_file((project_dir / args.old_env).resolve())
    new_env = parse_env_file((project_dir / args.new_env).resolve())

    old_pg_user = old_env.get("POSTGRES_USER", "db_user")
    old_pg_pass = old_env.get("POSTGRES_PASSWORD", "db_password")
    old_pg_db = old_env.get("POSTGRES_DB", "bakabooru")
    old_minio_user = old_env.get("MINIO_ROOT_USER", "minio_user")
    old_minio_pass = old_env.get("MINIO_ROOT_PASSWORD", "minio_password")
    old_minio_bucket = old_env.get("MINIO_BUCKET_NAME", "images")

    new_s3_user = new_env.get("S3_ACCESS_KEY", "bakabooru")
    new_s3_pass = new_env.get("S3_SECRET_KEY", "bakabooru_secret")
    new_s3_bucket = new_env.get("S3_BUCKET", "assets")

    v2_network = detect_v2_network(project_dir)
    print(f"[INFO] 检测到 v2 Docker 网络：{v2_network}")

    try:
        docker_rm_force(V1_PG_CONTAINER)
        docker_rm_force(V1_MINIO_CONTAINER)
        docker_rm_force(V2_MINIO_PROXY_CONTAINER)

        print(f"[1/4] 启动临时旧版 PostgreSQL 容器读取 {old_pg_dir} ...")
        run_cmd([
            "docker", "run", "-d", "--rm",
            "--name", V1_PG_CONTAINER,
            "-e", f"POSTGRES_USER={old_pg_user}",
            "-e", f"POSTGRES_PASSWORD={old_pg_pass}",
            "-e", f"POSTGRES_DB={old_pg_db}",
            "-v", f"{old_pg_dir}:/var/lib/postgresql/data",
            "pgvector/pgvector:pg16",
        ])
        wait_for_pg(V1_PG_CONTAINER, old_pg_user, old_pg_db)

        select_sql = detect_v1_images_query(
            V1_PG_CONTAINER, old_pg_user, old_pg_db,
            include_gif=args.include_gif,
            limit=args.limit if args.limit > 0 else None,
        )
        rows = export_v1_images_csv(V1_PG_CONTAINER, old_pg_user, old_pg_db, select_sql)
        print(f"[1/4] 从旧库读取到 {len(rows)} 条图片记录（已忽略旧向量、旧标签与旧任务）。")

        if args.dry_run or not rows:
            print("[INFO] dry-run 模式或无可迁移数据，结束。")
            return 0

        print(f"[2/4] 启动临时旧版 MinIO 容器与 v2 MinIO 转发代理...")
        run_cmd([
            "docker", "run", "-d", "--rm",
            "--name", V1_MINIO_CONTAINER,
            "-p", f"127.0.0.1:{V1_MINIO_HOST_PORT}:9000",
            "-e", f"MINIO_ROOT_USER={old_minio_user}",
            "-e", f"MINIO_ROOT_PASSWORD={old_minio_pass}",
            "-v", f"{old_minio_dir}:/data",
            "minio/minio", "server", "/data",
        ])
        run_cmd([
            "docker", "run", "-d", "--rm",
            "--name", V2_MINIO_PROXY_CONTAINER,
            "--network", v2_network,
            "-p", f"127.0.0.1:{V2_MINIO_HOST_PORT}:9000",
            "alpine/socat", "TCP-LISTEN:9000,fork,reuseaddr", "TCP:minio:9000",
        ])
        wait_for_http(f"http://127.0.0.1:{V1_MINIO_HOST_PORT}/minio/health/live")
        wait_for_http(f"http://127.0.0.1:{V2_MINIO_HOST_PORT}/minio/health/live")

        v1_s3 = SimpleS3Client(f"http://127.0.0.1:{V1_MINIO_HOST_PORT}", old_minio_user, old_minio_pass)
        v2_s3 = SimpleS3Client(f"http://127.0.0.1:{V2_MINIO_HOST_PORT}", new_s3_user, new_s3_pass)

        print(f"[3/4] 开始并发迁移对象文件到新 MinIO 桶 `{new_s3_bucket}`（{args.workers} 线程）...")
        lock = threading.Lock()
        stats = {"copied": 0, "skipped": 0, "missing": 0, "failed": 0, "done": 0}
        valid_rows: list[dict[str, str]] = []
        started = time.time()

        def migrate_one(row: dict[str, str]) -> dict[str, str] | None:
            h = row["hash"]
            ext = row["extension"] or "jpg"
            src_orig = f"original/{h}"
            dst_orig = f"original/{h[:2]}/{h}"

            try:
                if v2_s3.exists(new_s3_bucket, dst_orig):
                    with lock:
                        stats["skipped"] += 1
                    return row

                fetched = v1_s3.get(old_minio_bucket, src_orig)
                if fetched is None:
                    with lock:
                        stats["missing"] += 1
                    return None
                orig_bytes, orig_ct = fetched
                if orig_ct == "application/octet-stream":
                    orig_ct = mimetypes.guess_type(f"a.{ext}")[0] or "application/octet-stream"
                v2_s3.put(new_s3_bucket, dst_orig, orig_bytes, orig_ct)

                with lock:
                    stats["copied"] += 1
                return row
            except Exception as exc:
                with lock:
                    stats["failed"] += 1
                    if stats["failed"] <= 10:
                        print(f"\n[WARN] 迁移对象 {h} 失败：{exc}", file=sys.stderr)
                return None
            finally:
                with lock:
                    stats["done"] += 1
                    done = stats["done"]
                    if done % 200 == 0 or done == len(rows):
                        elapsed = max(0.1, time.time() - started)
                        speed = done / elapsed
                        print(
                            f"\r  进度: {done}/{len(rows)} ({done * 100 / len(rows):.1f}%) | "
                            f"拷贝 {stats['copied']} · 跳过 {stats['skipped']} · 缺失 {stats['missing']} · 失败 {stats['failed']} | "
                            f"{speed:.1f} 张/秒",
                            end="",
                            flush=True,
                        )

        with concurrent.futures.ThreadPoolExecutor(max_workers=max(1, args.workers)) as pool:
            for res in pool.map(migrate_one, rows):
                if res is not None:
                    valid_rows.append(res)
        print()

        print(f"[4/4] 批量写入 {len(valid_rows)} 条图片元数据到 v2 PostgreSQL ...")
        inserted = import_rows_to_v2_postgres(project_dir, new_env, valid_rows)
        print(
            f"[DONE] 迁移完成！新增入库 {inserted} 条记录（已存在自动跳过 {len(valid_rows) - inserted} 条）。\n"
            "提示：请打开浏览器进入「模型与计算」页面，分别点击语义检索模型和自动标签模型的「补全缺失」按钮，后台将自动重建全部向量与标签。"
        )
        return 0
    finally:
        docker_rm_force(V1_PG_CONTAINER)
        docker_rm_force(V1_MINIO_CONTAINER)
        docker_rm_force(V2_MINIO_PROXY_CONTAINER)


if __name__ == "__main__":
    raise SystemExit(main())
