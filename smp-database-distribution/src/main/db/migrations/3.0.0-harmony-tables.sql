--  *********************************************************************
--  Harmony-owned tables (3.0.0)
--  *********************************************************************
CREATE TABLE HARMONY_SMP_LOCK (
    LOCK_KEY VARCHAR(100) NOT NULL,
    CREATED_AT datetime(6) NOT NULL,
    CONSTRAINT PK_HARMONY_SMP_LOCK PRIMARY KEY (LOCK_KEY)
);

INSERT INTO HARMONY_SMP_LOCK (LOCK_KEY, CREATED_AT) VALUES ('initial-admin-account', NOW(6));
INSERT INTO HARMONY_SMP_LOCK (LOCK_KEY, CREATED_AT) VALUES ('credential-expiration-alerts', NOW(6));
INSERT INTO HARMONY_SMP_LOCK (LOCK_KEY, CREATED_AT) VALUES ('system-certificate-alerts', NOW(6));
INSERT INTO HARMONY_SMP_LOCK (LOCK_KEY, CREATED_AT) VALUES ('extension-registration', NOW(6));
