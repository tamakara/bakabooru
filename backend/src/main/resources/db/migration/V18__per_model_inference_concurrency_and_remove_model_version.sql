ALTER TABLE ai_models DROP CONSTRAINT IF EXISTS ai_models_id_version_key;
ALTER TABLE ai_models DROP COLUMN IF EXISTS version;
ALTER TABLE ai_models DROP CONSTRAINT IF EXISTS chk_ai_models_status;
ALTER TABLE ai_models ADD CONSTRAINT chk_ai_models_status
    CHECK (status IN ('NOT_INSTALLED', 'PARTIAL', 'DOWNLOADING', 'RESTART_REQUIRED', 'READY', 'FAILED'));

INSERT INTO system_settings (setting_key, setting_value)
SELECT 'inference.concurrency.' || model_id, setting_value
FROM system_settings
CROSS JOIN (VALUES ('camie-tagger-v2'), ('clip-vit-base-patch32')) AS models(model_id)
WHERE setting_key = 'inference.concurrency'
ON CONFLICT (setting_key) DO NOTHING;

DELETE FROM system_settings WHERE setting_key = 'inference.concurrency';
