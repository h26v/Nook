-- Why a call ended (hangup, declined, cancelled, busy, failed, timeout), so a declined call is not shown as missed.
ALTER TABLE call_logs ADD COLUMN end_reason VARCHAR(16);
