-- Remove deprecated CLIP ViT-B/32 index and stale records
DROP INDEX IF EXISTS idx_emb_clip_b32_hnsw;

DELETE FROM analysis_jobs
WHERE model_id = 'clip-vit-base-patch32';

DELETE FROM image_embeddings
WHERE model_id = 'clip-vit-base-patch32';

UPDATE system_settings
SET setting_value = ''
WHERE setting_key = 'active_embedding_id'
  AND setting_value = 'clip-vit-base-patch32';
