ALTER TABLE key_permissions ADD algorithm VARCHAR(32);
ALTER TABLE key_permissions ADD quota INTEGER;
ALTER TABLE key_permissions ADD period_seconds INTEGER;
ALTER TABLE key_permissions ADD bucket_mark NUMBER(19) DEFAULT 0 NOT NULL;
ALTER TABLE key_permissions ADD bucket_units NUMBER(19) DEFAULT 0 NOT NULL;
ALTER TABLE key_permissions ADD admissions VARCHAR(4000);
