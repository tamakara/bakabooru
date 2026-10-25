import json
from unittest.mock import Mock
from urllib.error import URLError

from app.core import config_client, inference


def test_get_settings_uses_backend_batch_endpoint(monkeypatch):
    response = Mock()
    response.__enter__ = Mock(return_value=response)
    response.__exit__ = Mock(return_value=False)
    response.read.return_value = json.dumps({"values": {"inference.concurrency.clip-vit-base-patch32": "4"}}).encode()
    urlopen = Mock(return_value=response)
    monkeypatch.setattr(config_client.urllib.request, "urlopen", urlopen)

    key = "inference.concurrency.clip-vit-base-patch32"
    values = config_client.get_settings([key], {key: "1"})

    assert values == {key: "4"}
    request = urlopen.call_args.args[0]
    assert request.full_url.endswith("/internal/config?keys=" + key)


def test_get_settings_returns_safe_default_when_backend_is_unavailable(monkeypatch):
    monkeypatch.setattr(config_client.urllib.request, "urlopen", Mock(side_effect=URLError("offline")))

    key = "inference.concurrency.clip-vit-base-patch32"
    assert config_client.get_settings([key], {key: "1"}) == {
        key: "1"
    }


def test_concurrency_refresh_applies_value_and_preserves_it_on_failure(monkeypatch):
    monkeypatch.setattr(inference, "get_settings", Mock(side_effect=[
        {"model.active-tagger-id": "camie-tagger-v2", "model.active-clip-id": "clip-vit-base-patch32"},
        {"inference.concurrency.camie-tagger-v2": "4", "inference.concurrency.clip-vit-base-patch32": "2"},
    ]))
    assert inference.refresh_concurrency_from_backend() is True
    assert inference._concurrency["camie-tagger-v2"] == 4

    monkeypatch.setattr(inference, "get_settings", Mock(side_effect=RuntimeError("offline")))
    assert inference.refresh_concurrency_from_backend() is False
    assert inference._concurrency["camie-tagger-v2"] == 4
