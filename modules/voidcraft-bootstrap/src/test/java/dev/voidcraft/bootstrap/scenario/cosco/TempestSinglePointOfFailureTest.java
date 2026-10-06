package dev.voidcraft.bootstrap.scenario.cosco;

/** {@link CapitalSinglePointOfFailureTest} for the USS Tempest. */
class TempestSinglePointOfFailureTest extends CapitalSinglePointOfFailureTest {

    @Override
    HullProfile profile() {
        return HullProfile.TEMPEST;
    }
}
