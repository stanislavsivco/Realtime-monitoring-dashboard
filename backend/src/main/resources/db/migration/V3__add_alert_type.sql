ALTER TABLE alerts ADD COLUMN IF NOT EXISTS type varchar(255);

UPDATE alerts
SET type = CASE
    WHEN message LIKE 'Device % is offline: no metrics for over %' THEN 'OFFLINE'
    ELSE 'LOAD'
END
WHERE type IS NULL;

ALTER TABLE alerts ALTER COLUMN type SET NOT NULL;

ALTER TABLE alerts DROP CONSTRAINT IF EXISTS alerts_type_check;
ALTER TABLE alerts ADD CONSTRAINT alerts_type_check CHECK (type IN ('LOAD', 'OFFLINE', 'DISK_TREND', 'RAM_TREND'));
