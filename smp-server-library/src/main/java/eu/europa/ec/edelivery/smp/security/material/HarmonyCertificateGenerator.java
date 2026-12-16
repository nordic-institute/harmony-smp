package eu.europa.ec.edelivery.smp.security.material;

import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.ExtendedKeyUsage;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.asn1.x509.KeyPurposeId;
import org.bouncycastle.asn1.x509.KeyUsage;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;

import javax.security.auth.x500.X500Principal;

/**
 * The component's certificate-generation home, carrying the two profiles the platform generates
 * when an operator brought no material of their own. The TLS endpoint certificate declares both
 * server and client authentication, because the same keystore also presents this node as a client
 * on outbound two-way TLS. The metadata signing certificate declares no extended key usage at all,
 * which under RFC 5280 means unrestricted: it is imported by a peer directly as a trust anchor, and
 * a usage list would only narrow what that peer may accept it for.
 *
 * <p>Validity is five years, chosen against the failure that actually happens on self-signed
 * material: an installation nobody revisits until its certificate expires. The start is backdated
 * one day so a node whose clock runs behind its peers is not refused for a certificate that is not
 * valid yet.
 *
 * <p>The subject is parsed by the JDK, the way keytool parses a {@code -dname}. Its RDN sequence
 * becomes part of the X.500 name. The JDK's RFC 2253 output is the stable external rendering, while
 * principal equality decides whether spellings name the same subject.
 *
 * <p>Keys come from the default JCE provider and the certificate from the BouncyCastle builders
 * without registering the provider: nothing pre-Tomcat has registered it and nothing here needs it
 * registered.
 */
public final class HarmonyCertificateGenerator {

    private static final String KEY_ALGORITHM = "RSA";

    private static final int KEY_SIZE = 3072;

    private static final String SIGNATURE_ALGORITHM = "SHA256withRSA";

    private static final int SERIAL_BITS = 128;

    private static final Duration BACKDATE = Duration.ofDays(1);

    private static final Duration VALIDITY = Duration.ofDays(1826);

    private static final SecureRandom RANDOM = new SecureRandom();

    /** Which of the two profiles a generated certificate takes. */
    public enum CertificateProfile {
        /**
         * The metadata-signing certificate a peer imports as a trust anchor: no extended key usage.
         */
        SIGNING,
        /** The endpoint certificate: server and client authentication. */
        TLS_ENDPOINT
    }

    private HarmonyCertificateGenerator() {
    }

    public static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance(KEY_ALGORITHM);
            keyPairGenerator.initialize(KEY_SIZE, RANDOM);
            return keyPairGenerator.generateKeyPair();
        } catch (GeneralSecurityException keyFailure) {
            throw new IllegalStateException("Could not generate a " + KEY_SIZE + " bit "
                    + KEY_ALGORITHM + " key pair", keyFailure);
        }
    }

    /**
     * A self-signed certificate of the given profile over the given key pair.
     *
     * @param subjectAlternativeName the DNS name or IP address the endpoint answers on, in the
     *                               {@code DNS:host} or {@code IP:address} form, or null for none.
     *                               The signing profile carries none: it names an organisation
     *                               rather than an endpoint
     */
    public static X509Certificate selfSignedCertificate(CertificateProfile profile, KeyPair keyPair,
                                                        String distinguishedName,
                                                        String subjectAlternativeName) {
        if (profile == CertificateProfile.SIGNING && subjectAlternativeName != null
                && !subjectAlternativeName.isBlank()) {
            throw new IllegalArgumentException("The signing profile carries no subject alternative name");
        }
        Instant notBefore = Instant.now().minus(BACKDATE);
        X500Principal subject = new X500Principal(distinguishedName);
        try {
            JcaX509v3CertificateBuilder certificate = new JcaX509v3CertificateBuilder(subject, serialNumber(),
                    Date.from(notBefore), Date.from(notBefore.plus(VALIDITY)), subject, keyPair.getPublic());
            certificate.addExtension(Extension.basicConstraints, true, new BasicConstraints(false));
            certificate.addExtension(Extension.keyUsage, true,
                    new KeyUsage(KeyUsage.digitalSignature | KeyUsage.keyEncipherment));
            certificate.addExtension(Extension.subjectKeyIdentifier, false,
                    new JcaX509ExtensionUtils().createSubjectKeyIdentifier(keyPair.getPublic()));
            if (profile == CertificateProfile.TLS_ENDPOINT) {
                certificate.addExtension(Extension.extendedKeyUsage, false, new ExtendedKeyUsage(
                        new KeyPurposeId[]{KeyPurposeId.id_kp_serverAuth, KeyPurposeId.id_kp_clientAuth}));
            }
            if (subjectAlternativeName != null && !subjectAlternativeName.isBlank()) {
                certificate.addExtension(Extension.subjectAlternativeName, false,
                        new GeneralNames(generalName(subjectAlternativeName)));
            }
            return new JcaX509CertificateConverter().getCertificate(certificate.build(
                    new JcaContentSignerBuilder(SIGNATURE_ALGORITHM).build(keyPair.getPrivate())));
        } catch (Exception certificateFailure) {
            throw new IllegalStateException(
                    "Could not generate the self-signed certificate for [" + distinguishedName + "]",
                    certificateFailure);
        }
    }

    /**
     * The subject alternative name in the {@code DNS:} or {@code IP:} form the certificate
     * variables use. An address literal has to travel as an IP entry: a host-name check against a
     * numeric name never matches a DNS entry.
     */
    private static GeneralName generalName(String subjectAlternativeName) {
        String[] typeAndValue = subjectAlternativeName.split(":", 2);
        if (typeAndValue.length == 2 && "IP".equalsIgnoreCase(typeAndValue[0])) {
            return new GeneralName(GeneralName.iPAddress, typeAndValue[1]);
        }
        String host = typeAndValue.length == 2 ? typeAndValue[1] : typeAndValue[0];
        return new GeneralName(GeneralName.dNSName, host);
    }

    /**
     * A positive serial with the full width set, so it never carries less entropy than declared.
     */
    private static BigInteger serialNumber() {
        return new BigInteger(SERIAL_BITS - 1, RANDOM).setBit(SERIAL_BITS - 1);
    }
}
