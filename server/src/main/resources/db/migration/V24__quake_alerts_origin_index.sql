-- The same-quake duplicate lookup (QuakeAlertRepository.findAlertedBetween) filters on
-- (country, origin_time) among rows that were sent. Partial index: only sent rows can match.
CREATE INDEX idx_quake_alerts_country_origin_sent
    ON quake_alerts (country, origin_time)
    WHERE alerted_magnitude IS NOT NULL;
