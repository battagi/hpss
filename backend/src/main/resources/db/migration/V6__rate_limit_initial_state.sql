-- V5 used zero for an unused token bucket. Reserve -1 for fresh state so an
-- exhausted bucket at timestamp zero is not mistaken for a new bucket.
UPDATE key_permissions SET bucket_mark=-1
WHERE algorithm='TOKEN_BUCKET' AND bucket_mark=0 AND bucket_units=0;
