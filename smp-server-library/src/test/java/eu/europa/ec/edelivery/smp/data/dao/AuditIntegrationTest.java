/*-
 * #START_LICENSE#
 * smp-webapp
 * %%
 * Copyright (C) 2017 - 2024 European Commission | eDelivery | DomiSMP
 * %%
 * Licensed under the EUPL, Version 1.2 or – as soon they will be approved by the European Commission - subsequent
 * versions of the EUPL (the "Licence");
 * You may not use this work except in compliance with the Licence.
 * You may obtain a copy of the Licence at:
 *
 * [PROJECT_HOME]\license\eupl-1.2\license.txt or https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the Licence is
 * distributed on an "AS IS" basis, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the Licence for the specific language governing permissions and limitations under the Licence.
 * #END_LICENSE#
 */
package eu.europa.ec.edelivery.smp.data.dao;

import eu.europa.ec.edelivery.smp.data.enums.CredentialTargetType;
import eu.europa.ec.edelivery.smp.data.enums.CredentialType;
import eu.europa.ec.edelivery.smp.data.model.BaseEntity;
import eu.europa.ec.edelivery.smp.data.model.DBAlert;
import eu.europa.ec.edelivery.smp.data.model.DBDomain;
import eu.europa.ec.edelivery.smp.data.model.doc.DBResource;
import eu.europa.ec.edelivery.smp.data.model.doc.DBSubresource;
import eu.europa.ec.edelivery.smp.data.model.user.DBCertificate;
import eu.europa.ec.edelivery.smp.data.model.user.DBCredential;
import eu.europa.ec.edelivery.smp.data.model.user.DBUser;
import eu.europa.ec.edelivery.smp.data.ui.enums.AlertStatusEnum;
import eu.europa.ec.edelivery.smp.data.ui.enums.AlertTypeEnum;
import org.hibernate.envers.AuditReader;
import org.hibernate.envers.AuditReaderFactory;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceUnit;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static eu.europa.ec.edelivery.smp.testutil.TestDBUtils.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Purpose of class is to test all Audit classes and  methods with database.
 *
 * @author Joze Rihtarsic
 * @since 4.1
 */
class AuditIntegrationTest extends AbstractBaseDao {
    private static final Logger LOG = LoggerFactory.getLogger(AuditIntegrationTest.class);

    // because envers creates audit on commit we use PersistenceUnit to control commit...
    // (instead of  PersistenceContext and transaction annotations... )
    @PersistenceUnit
    EntityManagerFactory emf;

    @Test
    void testClassesForAudit() {
        AuditReader ar = AuditReaderFactory.get(emf.createEntityManager());
        assertTrue(ar.isEntityClassAudited(DBResource.class));
        assertTrue(ar.isEntityClassAudited(DBSubresource.class));
        assertTrue(ar.isEntityClassAudited(DBDomain.class));
        assertTrue(ar.isEntityClassAudited(DBUser.class));
        assertTrue(ar.isEntityClassAudited(DBCertificate.class));
        assertTrue(ar.isEntityClassAudited(DBAlert.class));
    }

    @Test
    void testAuditDBDomain() {

        DBDomain domain = createDBDomain();
        Map<String, Object> alterVal = new HashMap<>();
        alterVal.put("signatureKeyAlias", UUID.randomUUID().toString());
        alterVal.put("smlClientKeyAlias", UUID.randomUUID().toString());
        alterVal.put("smlSubdomain", UUID.randomUUID().toString());

        testAuditEntity(domain, alterVal);
    }

    @Test
    void testAuditDBAlert() {

        DBAlert dbAlert = createDBAlert();
        Map<String, Object> alterVal = new HashMap<>();
        alterVal.put("alertType", AlertTypeEnum.CREDENTIAL_IMMINENT_EXPIRATION);
        alterVal.put("alertStatus", AlertStatusEnum.FAILED);
        testAuditEntity(dbAlert, alterVal);
    }

    @Test
    void testAuditDBUser() {

        DBUser dbuser = createDBUser(UUID.randomUUID().toString());
        Map<String, Object> alterVal = new HashMap<>();
        alterVal.put("username", UUID.randomUUID().toString());
        alterVal.put("emailAddress", UUID.randomUUID().toString());
        testAuditEntity(dbuser, alterVal);
    }

    @Test
    void testAuditDBCredentials() {
        DBUser user = createDBUser("Credential-test");
        persist(user);

        DBCredential dbCredential = createDBCredential("test");
        dbCredential.setUser(user);
        Map<String, Object> alterVal = new HashMap<>();
        alterVal.put("name", UUID.randomUUID().toString());
        alterVal.put("value", UUID.randomUUID().toString());
        alterVal.put("credentialType", CredentialType.CAS);
        alterVal.put("credentialTarget", CredentialTargetType.REST_API);
        alterVal.put("changedOn", OffsetDateTime.now().plusMinutes(30));
        alterVal.put("activeFrom", OffsetDateTime.now().plusMinutes(30));
        alterVal.put("sequentialLoginFailureCount", 10);

        testAuditEntity(dbCredential, alterVal);

        DBCredential markerCredential = createDBCredential("marker-history");
        markerCredential.setUser(user);
        try (EntityManager em = emf.createEntityManager()) {
            persist(em, markerCredential);
            Long id = markerCredential.getId();
            markerCredential.setChangeRequired(true);
            update(em, markerCredential);
            markerCredential.setChangeRequired(false);
            update(em, markerCredential);
            em.clear();

            AuditReader reader = AuditReaderFactory.get(em);
            List<Number> revisions = reader.getRevisions(DBCredential.class, id);
            assertEquals(3, revisions.size());
            assertFalse(reader.find(DBCredential.class, id, revisions.get(0)).isChangeRequired());
            assertTrue(reader.find(DBCredential.class, id, revisions.get(1)).isChangeRequired());
            assertFalse(reader.find(DBCredential.class, id, revisions.get(2)).isChangeRequired());

            // Reproduce a revision written before this property was audited.
            em.getTransaction().begin();
            assertEquals(1, em.createNativeQuery("UPDATE SMP_CREDENTIAL_AUD SET CHANGE_REQUIRED = NULL"
                            + " WHERE ID = :id AND REV = :revision")
                    .setParameter("id", id).setParameter("revision", revisions.get(0)).executeUpdate());
            em.getTransaction().commit();
            em.clear();
            AuditReader historicalReader = AuditReaderFactory.get(em);
            assertFalse(historicalReader.find(DBCredential.class, id, revisions.get(0)).isChangeRequired());
            assertNull(em.createNativeQuery("SELECT CHANGE_REQUIRED FROM SMP_CREDENTIAL_AUD"
                            + " WHERE ID = :id AND REV = :revision")
                    .setParameter("id", id).setParameter("revision", revisions.get(0)).getSingleResult());
            assertEquals(revisions, historicalReader.getRevisions(DBCredential.class, id));
        }
    }

    @Test
    void testAuditDBCredentialsWithCertificate() {
        DBUser dbuser = createDBUser(UUID.randomUUID().toString());
        persist(dbuser);

        DBCertificate cert = createDBCertificate();
        DBCredential dbCredential = createDBCredential(dbuser, cert.getCertificateId(), null, CredentialType.CERTIFICATE, CredentialTargetType.REST_API);
        dbCredential.setCertificate(cert);

        Map<String, Object> alterValCert = new HashMap<>();
        alterValCert.put("certificateId", UUID.randomUUID().toString());
        alterValCert.put("validFrom", OffsetDateTime.now());
        alterValCert.put("validTo", OffsetDateTime.now());
        testAuditSubEntity(dbCredential, cert, alterValCert);
    }
/*


    @Test
    void testAuditDBResource() {
        DBResource resource = createDBResource();
        resource.setDocument(createDBDocument());
        Map<String, Object> alterVal = new HashMap<>();
        alterVal.put("registered", true);
        alterVal.put("visibility", VisibilityType.PRIVATE);
        testAuditEntity(resource,  alterVal);
    }
*/

    /**
     * Method updates value in Map, then checks if revision increased. Last test in removing the entity.
     *
     * @param entity
     * @param alterValues
     */
    private void testAuditEntity(BaseEntity entity, Map<String, Object> alterValues) {
        testAuditSubEntity(entity, entity, alterValues);
    }

    /**
     * Method tests altering of sub-entity parameters. Update and remove is done on master entity
     *
     * @param entity
     * @param subEntity
     * @param alterValues
     */
    private void testAuditSubEntity(BaseEntity entity, BaseEntity subEntity, Map<String, Object> alterValues) {
        EntityManager em = emf.createEntityManager();

        AuditReader ar = AuditReaderFactory.get(em);
        // persist
        persist(em, entity);
        Object dbId = subEntity.getId();
        LOG.info("Store main entity with id [{}]", dbId);
        int iRevSize = ar.getRevisions(subEntity.getClass(), dbId).size();
        // update
        if (alterValues != null && !alterValues.isEmpty()) { // set value to detail
            alterValues.forEach((prop, val) -> {
                ReflectionTestUtils.setField(subEntity, prop, val, val.getClass());
            });
            update(em, entity); // master
            assertEquals(++iRevSize, ar.getRevisions(subEntity.getClass(), dbId).size());
        }
        // remove master
        remove(em, entity.getClass(), entity.getId());
        assertEquals(++iRevSize, ar.getRevisions(subEntity.getClass(), dbId).size());
        em.close();
    }

    private void persist(EntityManager em, Object dbEntity) {
        em.getTransaction().begin();
        em.persist(dbEntity);
        em.getTransaction().commit();
    }

    private void persist(Object dbEntity) {
        EntityManager em = emf.createEntityManager();
        em.getTransaction().begin();
        em.persist(dbEntity);
        em.getTransaction().commit();
        em.close();
    }

    private void update(EntityManager em, Object dbEntity) {
        em.getTransaction().begin();
        em.merge(dbEntity);
        em.getTransaction().commit();
    }

    private void remove(EntityManager em, Class cls, Object dbId) {
        em.getTransaction().begin();
        // get attached reference to delete it
        Object dbEntity = em.getReference(cls, dbId);

        em.remove(dbEntity);
        em.getTransaction().commit();
    }
}
