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
import static org.junit.jupiter.api.Assertions.assertFalse;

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
    void theConvergenceRunsLast() throws Exception {
        List<String> ids = changeSetIds();
        assertEquals("3.0.0-converge", ids.get(ids.size() - 1),
                "the convergence is not the last changeset: " + ids);
    }

    @Test
    void theGuardsDecideFromTheHistoryAndNeverFromTheSchema() throws Exception {
        assertEquals(List.of(), changeSetsAskingForATable(),
                "changesets of " + WRAPPER + " that ask the schema for a table");
        assertUpgradeBlockAsksForTheInstallation();

        assertRunsOnlyWithoutAnyOf("3.0.0-init", List.of(
                "harmony-smp/db.changelog.xml::2.0.0-init::harmony",
                "/opt/harmony-smp/db/migrations/0002-Upgrade_4.2.sql::0002:001::root"));
        assertRunsOnlyWithoutAnyOf("2.0.0-init", List.of(
                "harmony-smp/db.changelog.xml::3.0.0-init::harmony"));
    }

    private static List<String> changeSetsAskingForATable() throws Exception {
        List<String> holders = new ArrayList<>();
        NodeList questions = wrapper().getElementsByTagName("tableExists");
        for (int i = 0; i < questions.getLength(); i++) {
            Node holder = questions.item(i);
            while (!"changeSet".equals(holder.getNodeName()) && holder.getParentNode() instanceof Element) {
                holder = holder.getParentNode();
            }
            holders.add("changeSet".equals(holder.getNodeName())
                    ? ((Element) holder).getAttribute("id") : "outside any changeset");
        }
        return holders;
    }

    private static void assertUpgradeBlockAsksForTheInstallation() throws Exception {
        Element changeLog = wrapper().getDocumentElement();
        Element installation = (Element) changeLog.getElementsByTagName("changeSet").item(0);
        String question = "SELECT COUNT(*) FROM DATABASECHANGELOG WHERE ID = '" + installation.getAttribute("id")
                + "' AND AUTHOR = 'harmony' AND FILENAME = '" + changeLog.getAttribute("logicalFilePath")
                + "' AND EXECTYPE = 'EXECUTED'";

        List<Element> upgradeBlock = upgradeBlock(changeLog);
        assertFalse(upgradeBlock.isEmpty(), "no upgrade block in " + WRAPPER);
        for (Element changeSet : upgradeBlock) {
            String subject = "changeset " + changeSet.getAttribute("id") + " of " + WRAPPER;
            NodeList checks = changeSet.getElementsByTagName("sqlCheck");
            assertEquals(1, checks.getLength(), "sqlCheck conditions of " + subject);
            Element check = (Element) checks.item(0);
            assertEquals("0", check.getAttribute("expectedResult"), "expected result in " + subject);
            assertEquals(question, check.getTextContent().replaceAll("\\s+", " ").trim(),
                    "question asked by " + subject);
        }
    }

    /** Every changeset but the inits and the steps from a 1.x origin, whose rows root wrote. */
    private static List<Element> upgradeBlock(Element changeLog) {
        List<Element> block = new ArrayList<>();
        NodeList changeSets = changeLog.getElementsByTagName("changeSet");
        for (int i = 0; i < changeSets.getLength(); i++) {
            Element changeSet = (Element) changeSets.item(i);
            if (!changeSet.getAttribute("id").endsWith("-init") && !comesFromLegacyOrigin(changeSet)) {
                block.add(changeSet);
            }
        }
        return block;
    }

    private static boolean comesFromLegacyOrigin(Element changeSet) {
        NodeList executed = changeSet.getElementsByTagName("changeSetExecuted");
        for (int i = 0; i < executed.getLength(); i++) {
            if ("root".equals(((Element) executed.item(i)).getAttribute("author"))) {
                return true;
            }
        }
        return false;
    }

    private static void assertRunsOnlyWithoutAnyOf(String changeSetId, List<String> origins) throws Exception {
        String subject = "changeset " + changeSetId + " of " + WRAPPER;
        List<String> excluded = new ArrayList<>();
        NodeList executed = changeSet(changeSetId).getElementsByTagName("changeSetExecuted");
        for (int i = 0; i < executed.getLength(); i++) {
            Element origin = (Element) executed.item(i);
            assertEquals("not", origin.getParentNode().getNodeName(),
                    "an origin is required and not excluded by " + subject);
            excluded.add(origin.getAttribute("changeLogFile") + "::" + origin.getAttribute("id")
                    + "::" + origin.getAttribute("author"));
        }
        assertEquals(origins, excluded, "origins excluded by " + subject);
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
