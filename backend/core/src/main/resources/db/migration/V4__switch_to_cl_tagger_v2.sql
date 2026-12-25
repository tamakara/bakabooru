-- Switch default tagger model from Camie Tagger V2 to CL Tagger v2 and migrate to per-model thresholds
DELETE FROM analysis_jobs
WHERE model_id = 'camie-tagger-v2';

UPDATE system_settings
SET setting_value = ''
WHERE setting_key = 'model.active-tagger-id'
  AND setting_value = 'camie-tagger-v2';

UPDATE system_settings
SET setting_value = ''
WHERE setting_key = 'model.active-embedding-id'
  AND setting_value = 'clip-vit-base-patch32';

DELETE FROM system_settings
WHERE setting_key = 'analysis.tag-threshold';
