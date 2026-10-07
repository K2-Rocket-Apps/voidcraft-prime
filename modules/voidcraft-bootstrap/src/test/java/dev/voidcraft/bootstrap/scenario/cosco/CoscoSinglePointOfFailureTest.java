package dev.voidcraft.bootstrap.scenario.cosco;

/** {@link CapitalSinglePointOfFailureTest} for the USS Cosco. */
class CoscoSinglePointOfFailureTest extends CapitalSinglePointOfFailureTest {

    @Override
    HullProfile profile() {
        return HullProfile.COSCO;
    }
}
