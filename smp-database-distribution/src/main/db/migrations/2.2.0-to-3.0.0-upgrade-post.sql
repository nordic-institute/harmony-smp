-- Harmony post layer of the 2.2.0 to 3.0.0 upgrade. Runs after the pristine upstream script.

-- 1) The document-certificate key the upstream script adds is not part of the contract
--    (one certificate may serve several documents), and it must go before the conversion
--    below because a full-value unique over varchar(1024) cannot exist under utf8mb4.
ALTER TABLE SMP_DOCUMENT_CERTIFICATE DROP INDEX UK7gl0tu846ixaiplii4tku1cqc;

-- 2) The tables the upstream script created under utf8 converge on the schema's utf8mb4_bin.
ALTER TABLE SMP_PERIODICAL_ALERT CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;
ALTER TABLE SMP_PERIODICAL_ALERT_AUD CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;
ALTER TABLE SMP_DOMAIN_DOC_TMPL CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;
ALTER TABLE SMP_DOMAIN_DOC_TMPL_AUD CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;
ALTER TABLE SMP_DOCUMENT_CERTIFICATE CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;
ALTER TABLE SMP_DOCUMENT_CERTIFICATE_AUD CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;

-- 3) The columns the upstream script added with an explicit utf8 clause take the schema's
--    charset, with the canonical definition of the fresh snapshot.
ALTER TABLE SMP_DOMAIN MODIFY SML_CLIENT_KEY_CHANGE_ALIAS varchar(255) COMMENT 'Client key alias used to update the certificate for SML integration';
ALTER TABLE SMP_DOMAIN_AUD MODIFY SML_CLIENT_KEY_CHANGE_ALIAS varchar(255);
ALTER TABLE SMP_RESOURCE_DEF MODIFY URL_SEGMENT_OPTIONAL varchar(128) COMMENT 'Comma separated optional resources url_segment.';
ALTER TABLE SMP_RESOURCE_DEF_AUD MODIFY URL_SEGMENT_OPTIONAL varchar(128);
ALTER TABLE SMP_SUBRESOURCE_DEF MODIFY URL_SEGMENT_OPTIONAL varchar(128) COMMENT 'Comma separated optional subresources url_segment.';
ALTER TABLE SMP_SUBRESOURCE_DEF_AUD MODIFY URL_SEGMENT_OPTIONAL varchar(128);

-- 4) Shape the upstream script leaves short of the fresh snapshot.
ALTER TABLE SMP_RESOURCE_MEMBER MODIFY MEMBERSHIP_ROLE enum('ADMIN','VIEWER');
ALTER TABLE SMP_RESOURCE_MEMBER_AUD MODIFY MEMBERSHIP_ROLE enum('ADMIN','VIEWER');
ALTER TABLE SMP_RESOURCE MODIFY SML_REGISTERED bit;
ALTER TABLE SMP_SUBRESOURCE_DEF DROP INDEX UK_pmdcnfwm5in2q9ky0b6dlgqvi;

-- 5) The fresh snapshot carries no table comments. The legacy bootstrap left these.
ALTER TABLE SMP_ALERT                  COMMENT='';
ALTER TABLE SMP_CERTIFICATE            COMMENT='';
ALTER TABLE SMP_CONFIGURATION          COMMENT='';
ALTER TABLE SMP_CREDENTIAL             COMMENT='';
ALTER TABLE SMP_DOCUMENT               COMMENT='';
ALTER TABLE SMP_DOCUMENT_VERSION       COMMENT='';
ALTER TABLE SMP_DOCUMENT_VERSION_EVENT COMMENT='';
ALTER TABLE SMP_DOMAIN                 COMMENT='';
ALTER TABLE SMP_DOMAIN_CONFIGURATION   COMMENT='';
ALTER TABLE SMP_EXTENSION              COMMENT='';
ALTER TABLE SMP_GROUP                  COMMENT='';
ALTER TABLE SMP_RESOURCE               COMMENT='';
ALTER TABLE SMP_RESOURCE_DEF           COMMENT='';
ALTER TABLE SMP_SUBRESOURCE            COMMENT='';
ALTER TABLE SMP_SUBRESOURCE_DEF        COMMENT='';
ALTER TABLE SMP_USER                   COMMENT='';

SET FOREIGN_KEY_CHECKS = @HARMONY_FK_CHECKS;
