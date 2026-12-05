package eu.europa.ec.edelivery.smp.config.init;

/**
 * What a boot may do with one identity store, decided from what the medium says about that store
 * alone. The inputs are its own custody row (the encrypted password the provisioning wrote),
 * whether an operator feed governs that password above the store, and whether the store file is on
 * disk. One installation-wide input joins them: whether any custody row exists at all, which is
 * what tells a first install apart from one that lost part of its state.
 *
 * <p>The table, complete:
 *
 * <pre>
 * custody row  feed  file  evidence   action
 * yes          any   yes   any        VALIDATE_KEEP
 * yes          any   no    any        FAIL_MISSING_STORES
 * no           yes   yes   any        VALIDATE_ADOPT
 * no           no    yes   any        FAIL_HALF_RESET
 * no           any   no    no         GENERATE
 * no           any   no    yes        FAIL_STORE_LOST
 * </pre>
 *
 * <p>Each store is judged by its own custody row, operator feed and file. The evidence input exists
 * so that generation never runs over the remains of a store that was lost: without it, an
 * installation missing one store's row and file would silently provision a second identity beside
 * the one it still has.
 *
 * <p>The store coordinates (its type and its file name) are not inputs here. They are ordinary
 * configuration read through the resolution ladder, and every way they can degrade is either
 * harmless or loud: a lost file name makes the boot look for the factory default path and refuse
 * that the store is missing, a lost type is absorbed by the runtime's keystore format
 * compatibility, and a type value naming no format fails the open.
 */
final class HarmonySecurityMaterialDecision {

    /** What the caller must do with the store, one value per cell of the table above. */
    enum StoreAction {
        /** The store is provisioned and present: prove it still opens, and keep it. */
        VALIDATE_KEEP,
        /** The operator brought the store and its password: prove it opens, then record it. */
        VALIDATE_ADOPT,
        /** Nothing of this store exists on an unprovisioned installation: create it. */
        GENERATE,
        /** The store is recorded but its file is gone. */
        FAIL_MISSING_STORES,
        /** The file is there with nothing recording it, and no operator claims it. */
        FAIL_HALF_RESET,
        /** A provisioned installation lost this store's record and its file together. */
        FAIL_STORE_LOST
    }

    /** What the medium says about one store: its custody row, its operator feed and its file. */
    record StoreState(boolean passwordRow, boolean passwordFeed, boolean file) {
    }

    private HarmonySecurityMaterialDecision() {
    }

    /**
     * @param provisionedEvidence whether the installation holds any custody row, the signal that a
     *                            provisioning completed here once
     */
    static StoreAction decide(StoreState store, boolean provisionedEvidence) {
        if (store.passwordRow()) {
            return store.file() ? StoreAction.VALIDATE_KEEP : StoreAction.FAIL_MISSING_STORES;
        }
        if (store.file()) {
            return store.passwordFeed() ? StoreAction.VALIDATE_ADOPT : StoreAction.FAIL_HALF_RESET;
        }
        return provisionedEvidence ? StoreAction.FAIL_STORE_LOST : StoreAction.GENERATE;
    }
}
