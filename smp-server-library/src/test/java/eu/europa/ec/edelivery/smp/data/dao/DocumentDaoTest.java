/*-
 * #START_LICENSE#
 * smp-server-library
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

import eu.europa.ec.edelivery.smp.data.enums.DocumentVersionStatusType;
import eu.europa.ec.edelivery.smp.data.enums.MembershipRoleType;
import eu.europa.ec.edelivery.smp.data.enums.VisibilityType;
import eu.europa.ec.edelivery.smp.data.model.doc.*;
import eu.europa.ec.edelivery.smp.data.model.user.DBCredential;
import eu.europa.ec.edelivery.smp.data.model.user.DBUser;
import eu.europa.ec.edelivery.smp.testutil.TestDBUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

import jakarta.transaction.Transactional;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The type Document dao test.
 **/
class DocumentDaoTest extends AbstractBaseDao {

    @Autowired
    DocumentDao testInstance;

    @BeforeEach
    public void prepareDatabase() {
        testUtilsDao.clearData();
        testUtilsDao.createResourceMemberships();
        testUtilsDao.createSubresources();
    }

    @Test
    void testPersistDocument() {

        DBDocument document = testUtilsDao.createAndPersistDocument(2, "value1", "schema1");

        assertNotNull(document.getId());
        assertEquals(2, document.getDocumentVersions().size());
        // the current version is 1
        assertEquals(2, document.getCurrentVersion());
    }


    @Test
    void getDocumentForResource() {
        Optional<DBDocument> result = testInstance.getDocumentForResource(testUtilsDao.getResourceD1G1RD1());

        assertTrue(result.isPresent());
        assertEquals(testUtilsDao.getDocumentD1G1RD1(), result.get());
        // the default setup  createResources  sets two versions (0 and 1 ) with current version 1
        assertEquals(2, result.get().getCurrentVersion());
    }


    @Test
    void getDocumentVersionsForResource() {
        List<DBDocumentVersion> result = testInstance.getDocumentVersionsForResource(testUtilsDao.getResourceD1G1RD1());

        assertEquals(2, result.size());
    }

    @Test
    void getCurrentDocumentVersionForResource() {

        Optional<DBDocumentVersion> result = testInstance.getCurrentDocumentVersionForResource(testUtilsDao.getResourceD1G1RD1());

        assertTrue(result.isPresent());
        // the default setup  createResources  sets two versions (0 and 1 ) with current version 1
        assertEquals(2, result.get().getVersion());
        // note that the versions are ordered by version desc
        assertEquals(testUtilsDao.getDocumentD1G1RD1().getDocumentVersions().get(0), result.get());
    }


    @Test
    void getDocumentVersionsForSubresource() {
        List<DBDocumentVersion> result = testInstance.getDocumentVersionsForSubresource(testUtilsDao.getSubresourceD1G1RD1_S1());

        assertEquals(2, result.size());
    }

    @Test
    void getCurrentDocumentVersionForSubresource() {

        Optional<DBDocumentVersion> result = testInstance.getCurrentDocumentVersionForSubresource(testUtilsDao.getSubresourceD1G1RD1_S1());

        assertTrue(result.isPresent());
        // the default setup  createResources  sets two versions (1 and 2 ) with current version 2
        assertEquals(1, result.get().getVersion());
        // note that the versions are ordered by version desc
        assertEquals(testUtilsDao.getDocumentD1G1RD1_S1().getDocumentVersions().get(1), result.get());
    }

    @Test
    @Transactional
    void testPersistDocumentProperty() {
        // given
        DBDocument document = testUtilsDao.createDocument(2, "value1", "schema1");
        DBDocumentProperty property1 = new DBDocumentProperty("property1", "value1", document);
        DBDocumentProperty property2 = new DBDocumentProperty("property2", "value1", document);
        document.getDocumentProperties().add(property1);
        document.getDocumentProperties().add(property2);
        // when
        testInstance.persistFlushDetach(document);
        // then
        DBDocument result = testInstance.find(document.getId());
        assertNotNull(result.getId());
        // different object instances
        assertNotSame(document, result);
        assertEquals(2, result.getDocumentProperties().size());
        assertEquals(property1, result.getDocumentProperties().get(0));
    }

    @Test
    void testPersistUnderReviewDocument() {
        DBResource createResourceWithStatusReview = testUtilsDao.createResource("review", "1-1-1", VisibilityType.PUBLIC,
                DocumentVersionStatusType.UNDER_REVIEW,
                testUtilsDao.getDomainResourceDefD1R1(), testUtilsDao.getGroupD1G1());

        testUtilsDao.createResourceMembership(MembershipRoleType.ADMIN, testUtilsDao.getUser1(), createResourceWithStatusReview, true);
        List<DBReviewDocumentVersionMapping> result = testInstance.getDocumentReviewListForUser(testUtilsDao.getUser1().getId(), -1, -1);
        Long resultCount = testInstance.getDocumentReviewListForUserCount(testUtilsDao.getUser1().getId());
        assertEquals(1, result.size());
        assertEquals(1, resultCount.intValue());
    }

    @ParameterizedTest
    @CsvSource({
            "UNDER_REVIEW, UNDER_REVIEW, 2",
            "UNDER_REVIEW, DRAFT, 1",
            "DRAFT, UNDER_REVIEW, 1",
            "DRAFT, DRAFT, 0"
    })
    void testPersistUnderReviewDocumentSubresource(String resourceStatus, String subresourceStatus, int expectedSize) {
        testUtilsDao.createResourceDefinitions();
        DBResource resource = testUtilsDao.createResource("review", "1-1-1", VisibilityType.PUBLIC,
                DocumentVersionStatusType.valueOf(resourceStatus),
                testUtilsDao.getDomainResourceDefD1R1(), testUtilsDao.getGroupD1G1());

        DBSubresource subres = testUtilsDao.createSubresource(resource, "1-1-1", "1-1-1",
                DocumentVersionStatusType.valueOf(subresourceStatus),
                testUtilsDao.getSubresourceDefSmpMetadata());

        testUtilsDao.createResourceMembership(MembershipRoleType.ADMIN, testUtilsDao.getUser1(), resource, true);

        List<DBReviewDocumentVersionMapping> dbDocumentVersions = testInstance.getDocumentReviewListForUser(testUtilsDao.getUser1().getId(), -1, -1);
        assertEquals(expectedSize, dbDocumentVersions.size());
    }

    /**
     * Test paginating the document review list for user . There are 10 document versions in the database.
     *
     * @param page         the page
     * @param pageSize     the page size
     * @param expectedSize the expected size
     */
    @ParameterizedTest
    @CsvSource({
            "'Return all', -1, -1, 20",
            "'Page not set: Return first page', 8, -1, 8",
            "'Return second page', 8, 1, 8",
            "'Return reminder page', 8, 2, 4",
            "'Page out of scope ', 8, 9, 0",
    })
    void testPersistUnderReviewDocumentSubresource(String desc, int pageSize, int page, int expectedSize) {
        // given 20 document versions revisions
        testUtilsDao.createResourceDefinitions();
        for (int i = 0; i < 10; i++) {
            DBResource resource = testUtilsDao.createResource("review-" + i, "1-1-1", VisibilityType.PUBLIC,
                    DocumentVersionStatusType.UNDER_REVIEW,
                    testUtilsDao.getDomainResourceDefD1R1(), testUtilsDao.getGroupD1G1());

            DBSubresource subres = testUtilsDao.createSubresource(resource, "1-1-1" + i, "1-1-1",
                    DocumentVersionStatusType.UNDER_REVIEW,
                    testUtilsDao.getSubresourceDefSmpMetadata());
            testUtilsDao.createResourceMembership(MembershipRoleType.ADMIN, testUtilsDao.getUser1(), resource, true);
        }
        // then
        List<DBReviewDocumentVersionMapping> dbDocumentVersions
                = testInstance.getDocumentReviewListForUser(testUtilsDao.getUser1().getId(), page, pageSize);
        assertEquals(expectedSize, dbDocumentVersions.size());
    }

    /**
     * A certificate identifies a subject, and the same subject can legitimately sign more than one
     * document and hold a login credential besides. The document side therefore does not constrain
     * the identifier to one row, and this case holds that open: the same identifier is carried by
     * two document certificates and by a user credential's certificate at once.
     */
    @Test
    void oneCertificateIdentifierIsCarriedByTwoDocumentsAndAUserCredential() {
        // the credential helper derives a username from the identifier, and that column holds 64
        String sharedIdentifier = "CN=shared-" + UUID.randomUUID().toString().substring(0, 8) + ",O=Harmony,C=SI";

        DBDocumentProperty firstProperty = persistCertifiedProperty("first", sharedIdentifier);
        DBDocumentProperty secondProperty = persistCertifiedProperty("second", sharedIdentifier);
        DBUser credentialOwner = TestDBUtils.createDBUserByCertificate(sharedIdentifier);
        testUtilsDao.persistFlushDetach(credentialOwner);

        assertEquals(sharedIdentifier,
                testUtilsDao.find(DBDocumentCertificate.class, firstProperty.getId()).getCertificateId());
        assertEquals(sharedIdentifier,
                testUtilsDao.find(DBDocumentCertificate.class, secondProperty.getId()).getCertificateId());
        assertEquals(sharedIdentifier,
                testUtilsDao.find(DBCredential.class, credentialOwner.getUserCredentials().get(0).getId())
                        .getCertificate().getCertificateId());
    }

    private DBDocumentProperty persistCertifiedProperty(String name, String certificateIdentifier) {
        // the helper asserts the current version is the second one, so it wants exactly two
        DBDocument document = testUtilsDao.createAndPersistDocument(2, name, "certificate-reuse-scheme");

        DBDocumentCertificate certificate = new DBDocumentCertificate();
        certificate.setCertificateId(certificateIdentifier);

        DBDocumentProperty property = new DBDocumentProperty();
        property.setDocument(document);
        property.setProperty(name);
        property.setValue(certificateIdentifier);
        property.setDocumentCertificate(certificate);
        certificate.setDocumentProperty(property);

        testUtilsDao.persistFlushDetach(property);
        return property;
    }

}
