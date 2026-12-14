CREATE INDEX visits_report_arrival ON visits (COALESCE(json_extract(correction, '$.arrival'), arrival));
