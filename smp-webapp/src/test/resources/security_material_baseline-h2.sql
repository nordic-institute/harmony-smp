-- The security-material half of the provisioned-install baseline staged before
-- the first Spring context of a clean build (see HarmonyTestInstallation). The
-- values mirror the security block of webapp_integration_test_data.sql, whose
-- per-test seeding runs only after a context exists.
--
-- The keystore password is seeded as raw ciphertext, encrypted under the
-- fixture encryption key, and the truststore password as a {DEC}{...} envelope,
-- which the reader accepts and unwraps without the key. The asymmetry is
-- deliberate and kept: both forms are legitimate stored values and this
-- baseline exercises both in one boot.

insert into SMP_CONFIGURATION (PROPERTY_NAME, PROPERTY_VALUE, CREATED_ON, LAST_UPDATED_ON) values ('encryption.key.filename','encryptionKey.key', NOW(),  NOW());
insert into SMP_CONFIGURATION (PROPERTY_NAME, PROPERTY_VALUE, CREATED_ON, LAST_UPDATED_ON) values ('smp.keystore.password', 'FarFJE2WUfY39SVRTFOqSg==', NOW(),  NOW());
insert into SMP_CONFIGURATION (PROPERTY_NAME, PROPERTY_VALUE, CREATED_ON, LAST_UPDATED_ON) values ('smp.keystore.filename', 'smp-keystore_multiple_domains.jks', NOW(),  NOW());
insert into SMP_CONFIGURATION (PROPERTY_NAME, PROPERTY_VALUE, CREATED_ON, LAST_UPDATED_ON) values ('smp.keystore.type', 'JKS', NOW(),  NOW());
insert into SMP_CONFIGURATION (PROPERTY_NAME, PROPERTY_VALUE, CREATED_ON, LAST_UPDATED_ON) values ('smp.truststore.filename', 'smp-truststore.jks', NOW(),  NOW());
insert into SMP_CONFIGURATION (PROPERTY_NAME, PROPERTY_VALUE, CREATED_ON, LAST_UPDATED_ON) values ('smp.truststore.type', 'JKS', NOW(),  NOW());
insert into SMP_CONFIGURATION (PROPERTY_NAME, PROPERTY_VALUE, CREATED_ON, LAST_UPDATED_ON) values ('smp.truststore.password', '{DEC}{test123}', NOW(),  NOW());
