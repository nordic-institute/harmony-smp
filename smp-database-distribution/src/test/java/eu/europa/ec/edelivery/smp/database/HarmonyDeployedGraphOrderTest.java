package eu.europa.ec.edelivery.smp.database;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HarmonyDeployedGraphOrderTest {

    private static final String WRAPPER = "src/main/db/db.changelog.xml";

    private static final List<String> UPGRADE_BODIES = List.of(
            "migrations/2.2.0-to-3.0.0-upgrade-pre.sql",
            "migrations/2.2.0-to-3.0.0-upgrade.sql",
            "migrations/2.2.0-to-3.0.0-upgrade-post.sql",
            "migrations/3.0.0-harmony-tables.sql",
            "migrations/3.0.0-credential-policy.sql");

    private static final List<String> ROLLBACK_BODIES = List.of(
            "migrations/2.2.0-to-3.0.0-rollback-pre.sql",
            "migrations/2.2.0-to-3.0.0-rollback.sql",
            "migrations/2.2.0-to-3.0.0-rollback-post.sql");

    @Test
    void installationAndUpgradeWrapTheirBodiesInTheOrderBothEnginesAccept() throws Exception {
        assertEquals(List.of("migrations/3.0.0-snapshot.sql", "migrations/3.0.0-harmony-tables.sql",
                "migrations/3.0.0-credential-policy.sql"), wrappedBodies(changeSet("3.0.0-init")));
        assertEquals(UPGRADE_BODIES, wrappedBodies(changeSet("3.0.0-upgrade")));
    }

    @Test
    void theUpgradeRollbackUndoesThemInTheMirrorOrder() throws Exception {
        assertEquals(ROLLBACK_BODIES, wrappedBodies(rollbackOf("3.0.0-upgrade")));
    }

    @Test
    void theConvergenceRunsLastAndOnlyOnADatabaseThatWasMigrated() throws Exception {
        List<String> ids = changeSetIds();
        assertEquals("3.0.0-converge", ids.get(ids.size() - 1),
                "the convergence is not the last changeset: " + ids);

        String guard = changeSet("3.0.0-converge").getElementsByTagName("sqlCheck")
                .item(0).getTextContent().replaceAll("\\s+", " ").trim();
        assertTrue(guard.contains("FILENAME = 'harmony-smp/db.changelog.xml' AND EXECTYPE = 'EXECUTED'"),
                "the convergence guard does not read this changelog's own ledger rows: " + guard);
    }

    private static List<String> changeSetIds() throws Exception {
        List<String> ids = new ArrayList<>();
        NodeList changeSets = wrapper().getElementsByTagName("changeSet");
        for (int i = 0; i < changeSets.getLength(); i++) {
            ids.add(((Element) changeSets.item(i)).getAttribute("id"));
        }
        return ids;
    }

    /** The bodies the element wraps, in declaration order, excluding any nested rollback. */
    private static List<String> wrappedBodies(Element element) {
        List<String> paths = new ArrayList<>();
        NodeList files = element.getElementsByTagName("sqlFile");
        for (int i = 0; i < files.getLength(); i++) {
            Element file = (Element) files.item(i);
            if (element.getTagName().equals("rollback") || !isInsideRollback(file)) {
                paths.add(file.getAttribute("path"));
            }
        }
        return paths;
    }

    private static boolean isInsideRollback(Node node) {
        for (Node parent = node.getParentNode(); parent != null; parent = parent.getParentNode()) {
            if ("rollback".equals(parent.getNodeName())) {
                return true;
            }
        }
        return false;
    }

    private static Element rollbackOf(String changeSetId) throws Exception {
        NodeList rollbacks = changeSet(changeSetId).getElementsByTagName("rollback");
        if (rollbacks.getLength() != 1) {
            throw new IllegalStateException("changeset " + changeSetId + " declares "
                    + rollbacks.getLength() + " rollbacks in " + WRAPPER);
        }
        return (Element) rollbacks.item(0);
    }

    private static Element changeSet(String changeSetId) throws Exception {
        NodeList changeSets = wrapper().getElementsByTagName("changeSet");
        for (int i = 0; i < changeSets.getLength(); i++) {
            Node node = changeSets.item(i);
            if (changeSetId.equals(((Element) node).getAttribute("id"))) {
                return (Element) node;
            }
        }
        throw new IllegalStateException("no changeset " + changeSetId + " in " + WRAPPER);
    }

    private static Document wrapper() throws ParserConfigurationException, SAXException, IOException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        Path file = Paths.get(System.getProperty("basedir", "."), WRAPPER);
        return factory.newDocumentBuilder().parse(file.toFile());
    }
}
