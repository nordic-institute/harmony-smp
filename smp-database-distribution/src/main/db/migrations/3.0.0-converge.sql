-- Migrated-path convergence on the canonical fresh shape.
-- Every MODIFY repeats the complete canonical column definition of the fresh snapshot.
-- Temporal precision: datetime(6), one COPY per table, writers wait behind a shared lock.

ALTER TABLE SMP_ALERT
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  MODIFY `PROCESSED_TIME` datetime(6) DEFAULT NULL,
  MODIFY `REPORTING_TIME` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_ALERT_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `PROCESSED_TIME` datetime(6) DEFAULT NULL,
  MODIFY `REPORTING_TIME` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_ALERT_PROPERTY
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_ALERT_PROPERTY_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_CERTIFICATE
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  MODIFY `VALID_FROM` datetime(6) DEFAULT NULL COMMENT 'Certificate valid from date.',
  MODIFY `VALID_TO` datetime(6) DEFAULT NULL COMMENT 'Certificate valid to date.',
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_CERTIFICATE_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `VALID_FROM` datetime(6) DEFAULT NULL,
  MODIFY `VALID_TO` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_CONFIGURATION
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_CONFIGURATION_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_CREDENTIAL
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  MODIFY `ACTIVE_FROM` datetime(6) DEFAULT NULL COMMENT 'Date when credential starts to be active',
  MODIFY `CHANGED_ON` datetime(6) DEFAULT NULL COMMENT 'Last date when credential was changed',
  MODIFY `LAST_ALERT_ON` datetime(6) DEFAULT NULL COMMENT 'Generated last password expire alert',
  MODIFY `EXPIRE_ON` datetime(6) DEFAULT NULL COMMENT 'Date when password will expire',
  MODIFY `LAST_FAILED_LOGIN_ON` datetime(6) DEFAULT NULL COMMENT 'Last failed login attempt',
  MODIFY `RESET_EXPIRE_ON` datetime(6) DEFAULT NULL COMMENT 'Date time when reset token will expire',
  MODIFY `CREDENTIAL_TARGET` enum('REST_API','UI') COLLATE utf8mb4_bin NOT NULL COMMENT 'Credential target UI, API',
  MODIFY `CREDENTIAL_TYPE` enum('ACCESS_TOKEN','CAS','CERTIFICATE','USERNAME_PASSWORD') COLLATE utf8mb4_bin NOT NULL COMMENT 'Credential type:  USERNAME, ACCESS_TOKEN, CERTIFICATE, CAS',
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_CREDENTIAL_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `ACTIVE_FROM` datetime(6) DEFAULT NULL,
  MODIFY `CHANGED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_ALERT_ON` datetime(6) DEFAULT NULL,
  MODIFY `EXPIRE_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_FAILED_LOGIN_ON` datetime(6) DEFAULT NULL,
  MODIFY `RESET_EXPIRE_ON` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_DOCUMENT
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_DOCUMENT_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_DOCUMENT_PROPERTY
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_DOCUMENT_PROPERTY_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_DOCUMENT_VERSION
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  MODIFY `STATUS` enum('APPROVED','DRAFT','PUBLISHED','REJECTED','RETIRED','UNDER_REVIEW') COLLATE utf8mb4_bin NOT NULL COMMENT 'Document version status',
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_DOCUMENT_VERSION_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_DOCUMENT_VERSION_EVENT
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  MODIFY `EVENT_ON` datetime(6) DEFAULT NULL COMMENT 'Date time of the event',
  MODIFY `EVENT_SOURCE` enum('CRON','OTHER','PLUGIN','REST_API','UI') COLLATE utf8mb4_bin NOT NULL COMMENT 'Event source UI, API',
  MODIFY `EVENT_TYPE` enum('APPROVE','CREATE','ERROR','PUBLISH','REJECT','REQUEST_REVIEW','RETIRE','SETTINGS_CHANGE','UPDATE') COLLATE utf8mb4_bin NOT NULL COMMENT 'Document version event type',
  MODIFY `EVENT_STATUS` enum('APPROVED','DRAFT','PUBLISHED','REJECTED','RETIRED','UNDER_REVIEW') COLLATE utf8mb4_bin NOT NULL COMMENT 'Document version event type',
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_DOMAIN
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  MODIFY `ENABLE_DOMAIN_TRUSTSTORE` bit(1) DEFAULT NULL COMMENT 'If enabled use the domain custom truststore to validate domain certificates, else it uses the system truststore',
  MODIFY `SML_CLIENT_KEY_CHANGE_ALIAS` varchar(255) COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'Client key alias used to update the certificate for SML integration',
  MODIFY `SML_CLIENT_KEY_CHANGE_DATE` datetime(6) DEFAULT NULL COMMENT 'Future date when to update the certificate for SML integration',
  MODIFY `SML_ENABLE_URL_DOMAIN_CODE_SUFFIX` bit(1) DEFAULT NULL COMMENT 'Append the domain code to SMP url when registering the SMP entry',
  MODIFY `VISIBILITY` enum('INTERNAL','PRIVATE','PUBLIC') COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'The visibility of the domain: PUBLIC, INTERNAL',
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_DOMAIN_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_DOMAIN_CONFIGURATION
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_DOMAIN_CONFIGURATION_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_DOMAIN_MEMBER
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_DOMAIN_MEMBER_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_DOMAIN_RESOURCE_DEF
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_DOMAIN_RESOURCE_DEF_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_EXTENSION
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_EXTENSION_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_GROUP
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_GROUP_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_GROUP_MEMBER
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_GROUP_MEMBER_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_RESOURCE
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_RESOURCE_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_RESOURCE_DEF
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  MODIFY `URL_SEGMENT_OPTIONAL` varchar(128) COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'Comma separated optional resources url_segment.',
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_RESOURCE_DEF_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_RESOURCE_MEMBER
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_RESOURCE_MEMBER_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_REV_INFO
  MODIFY `REVISION_DATE` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_SUBRESOURCE
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_SUBRESOURCE_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_SUBRESOURCE_DEF
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  MODIFY `URL_SEGMENT_OPTIONAL` varchar(128) COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'Comma separated optional subresources url_segment.',
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_SUBRESOURCE_DEF_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_USER
  MODIFY `CREATED_ON` datetime(6) NOT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) NOT NULL,
  MODIFY `APPLICATION_ROLE` enum('SYSTEM_ADMIN','USER') COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'User application role as USER, SYSTEM_ADMIN',
  ALGORITHM=COPY, LOCK=SHARED;
ALTER TABLE SMP_USER_AUD
  MODIFY `CREATED_ON` datetime(6) DEFAULT NULL,
  MODIFY `LAST_UPDATED_ON` datetime(6) DEFAULT NULL,
  ALGORITHM=COPY, LOCK=SHARED;

-- Comments on tables outside the temporal set: metadata only, the engine refuses rather than copies.
ALTER TABLE SMP_PERIODICAL_ALERT MODIFY `LAST_ALERT_ON` datetime(6) DEFAULT NULL COMMENT 'Date and time when the last alert was sent for this entity', ALGORITHM=INSTANT;

-- Envers audit tables: revision-leading primary key. The foreign key on REV stays in place and
-- the new key serves it. The index the engine had created for that key while the old primary
-- key did not lead with REV is retired by the engine in some histories and left standing in
-- others (a database regenerated from a 2.x release keeps it), so after the key swaps each one
-- is dropped where it is still there, through a prepared statement because MySQL accepts no
-- tolerance clause on this drop. The foreign key survives the drop because the new key leads
-- with REV.
ALTER TABLE SMP_ALERT_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, ID);
ALTER TABLE SMP_ALERT_PROPERTY_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, ID);
ALTER TABLE SMP_CERTIFICATE_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, ID);
ALTER TABLE SMP_CONFIGURATION_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, PROPERTY_NAME);
ALTER TABLE SMP_CREDENTIAL_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, ID);
ALTER TABLE SMP_DOCUMENT_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, ID);
ALTER TABLE SMP_DOCUMENT_PROPERTY_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, ID);
ALTER TABLE SMP_DOCUMENT_VERSION_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, ID);
ALTER TABLE SMP_DOMAIN_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, ID);
ALTER TABLE SMP_DOMAIN_CONFIGURATION_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, ID);
ALTER TABLE SMP_DOMAIN_MEMBER_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, ID);
ALTER TABLE SMP_DOMAIN_RESOURCE_DEF_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, ID);
ALTER TABLE SMP_EXTENSION_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, ID);
ALTER TABLE SMP_GROUP_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, ID);
ALTER TABLE SMP_GROUP_MEMBER_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, ID);
ALTER TABLE SMP_RESOURCE_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, ID);
ALTER TABLE SMP_RESOURCE_DEF_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, ID);
ALTER TABLE SMP_RESOURCE_MEMBER_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, ID);
ALTER TABLE SMP_SUBRESOURCE_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, ID);
ALTER TABLE SMP_SUBRESOURCE_DEF_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, ID);
ALTER TABLE SMP_USER_AUD DROP PRIMARY KEY, ADD PRIMARY KEY (REV, ID);

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_ALERT_AUD'
      AND INDEX_NAME = 'FKrw0qnto448ojlirpfmfntd8v2');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_ALERT_AUD DROP INDEX FKrw0qnto448ojlirpfmfntd8v2',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_ALERT_PROPERTY_AUD'
      AND INDEX_NAME = 'FKod33qjx87ih1a0skxl2sgddar');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_ALERT_PROPERTY_AUD DROP INDEX FKod33qjx87ih1a0skxl2sgddar',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_CERTIFICATE_AUD'
      AND INDEX_NAME = 'FKnrwm8en8vv10li8ihwnurwd9e');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_CERTIFICATE_AUD DROP INDEX FKnrwm8en8vv10li8ihwnurwd9e',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_CONFIGURATION_AUD'
      AND INDEX_NAME = 'FKd4yhbdlusovfbdti1fjkuxp9m');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_CONFIGURATION_AUD DROP INDEX FKd4yhbdlusovfbdti1fjkuxp9m',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_CREDENTIAL_AUD'
      AND INDEX_NAME = 'FKqjh6vxvb5tg0tvbkvi3k3xhe6');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_CREDENTIAL_AUD DROP INDEX FKqjh6vxvb5tg0tvbkvi3k3xhe6',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_DOCUMENT_AUD'
      AND INDEX_NAME = 'FKh9epnme26i271eixtvrpqejvi');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_DOCUMENT_AUD DROP INDEX FKh9epnme26i271eixtvrpqejvi',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_DOCUMENT_PROPERTY_AUD'
      AND INDEX_NAME = 'FK81057kcrugb1cfm0io5vkxtin');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_DOCUMENT_PROPERTY_AUD DROP INDEX FK81057kcrugb1cfm0io5vkxtin',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_DOCUMENT_VERSION_AUD'
      AND INDEX_NAME = 'FK4glqiu73939kpyyb6bhw822k3');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_DOCUMENT_VERSION_AUD DROP INDEX FK4glqiu73939kpyyb6bhw822k3',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_DOMAIN_AUD'
      AND INDEX_NAME = 'FK35qm8xmi74kfenugeonijodsg');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_DOMAIN_AUD DROP INDEX FK35qm8xmi74kfenugeonijodsg',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_DOMAIN_CONFIGURATION_AUD'
      AND INDEX_NAME = 'FKkelcga805bleh5x256hy5e1xb');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_DOMAIN_CONFIGURATION_AUD DROP INDEX FKkelcga805bleh5x256hy5e1xb',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_DOMAIN_MEMBER_AUD'
      AND INDEX_NAME = 'FKijiv1avufqo9iu5u0cj4v3pv7');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_DOMAIN_MEMBER_AUD DROP INDEX FKijiv1avufqo9iu5u0cj4v3pv7',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_DOMAIN_RESOURCE_DEF_AUD'
      AND INDEX_NAME = 'FKpujj9vb097i5w4loa3dxww2nj');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_DOMAIN_RESOURCE_DEF_AUD DROP INDEX FKpujj9vb097i5w4loa3dxww2nj',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_EXTENSION_AUD'
      AND INDEX_NAME = 'FKke7f9wbwvp1bmnlqh9hrfm0r');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_EXTENSION_AUD DROP INDEX FKke7f9wbwvp1bmnlqh9hrfm0r',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_GROUP_AUD'
      AND INDEX_NAME = 'FKeik3quor2dxho7bmyoxc2ug9o');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_GROUP_AUD DROP INDEX FKeik3quor2dxho7bmyoxc2ug9o',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_GROUP_MEMBER_AUD'
      AND INDEX_NAME = 'FK5pmorcyhwkaysh0a8xm99x6a8');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_GROUP_MEMBER_AUD DROP INDEX FK5pmorcyhwkaysh0a8xm99x6a8',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_RESOURCE_AUD'
      AND INDEX_NAME = 'FKlbbfltxw6qmph5w3i8c9qf6kb');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_RESOURCE_AUD DROP INDEX FKlbbfltxw6qmph5w3i8c9qf6kb',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_RESOURCE_DEF_AUD'
      AND INDEX_NAME = 'FKapswkgbdm9s4wwhx2cjduoniw');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_RESOURCE_DEF_AUD DROP INDEX FKapswkgbdm9s4wwhx2cjduoniw',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_RESOURCE_MEMBER_AUD'
      AND INDEX_NAME = 'FKknykp2wcby9fxk234yaaix1pe');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_RESOURCE_MEMBER_AUD DROP INDEX FKknykp2wcby9fxk234yaaix1pe',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_SUBRESOURCE_AUD'
      AND INDEX_NAME = 'FKffihyo233ldee8nejbkyclrov');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_SUBRESOURCE_AUD DROP INDEX FKffihyo233ldee8nejbkyclrov',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_SUBRESOURCE_DEF_AUD'
      AND INDEX_NAME = 'FK1dd2l0ujtncg9u7hl3c4rte63');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_SUBRESOURCE_DEF_AUD DROP INDEX FK1dd2l0ujtncg9u7hl3c4rte63',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;

SET @rev_index_present = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'SMP_USER_AUD'
      AND INDEX_NAME = 'FK2786r5minnkai3d22b191iiiq');
SET @drop_when_present = IF(@rev_index_present > 0,
    'ALTER TABLE SMP_USER_AUD DROP INDEX FK2786r5minnkai3d22b191iiiq',
    'DO 0');
PREPARE harmony_retire_rev_index FROM @drop_when_present;
EXECUTE harmony_retire_rev_index;
DEALLOCATE PREPARE harmony_retire_rev_index;
