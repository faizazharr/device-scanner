import kotlin.test.Test
import kotlin.test.assertEquals

class ModelSpecsTest {
    private fun state(model: String, present: Set<String>, label: String, checkable: Set<String> = ModelSpecs.labels.keys) =
        ModelSpecs.compare(ModelSpecs.find(model), present, checkable).first { it.label == label }.state

    @Test fun spenNotProvidedOnA52s() = assertEquals(FeatureState.TIDAK_DISEDIAKAN, state("SM-A528B", emptySet(), "S Pen"))

    @Test fun spenUnverifiedIsNotCalledMissing() = assertEquals(FeatureState.TIDAK_TERDETEKSI, state("SM-S928B", setOf(ModelSpecs.NFC), "S Pen"))

    @Test fun uwbMissingOnUltraIsFlagged() = assertEquals(FeatureState.HILANG, state("SM-S928B", setOf(ModelSpecs.NFC), "UWB (Ultra Wideband)"))

    @Test fun marketDependentNfcIsNeutral() = assertEquals(FeatureState.TIDAK_DISEDIAKAN, state("SM-A528B", emptySet(), "NFC"))

    @Test fun unknownModelNeverGuesses() = assertEquals(FeatureState.TIDAK_TERDETEKSI, state("SM-X999", emptySet(), "S Pen"))

    @Test fun unreadDataIsNotMissing() = assertEquals(FeatureState.TIDAK_TERDETEKSI, state("SM-S928B", emptySet(), "S Pen", checkable = emptySet()))

    @Test fun modelPrefixMatch() = assertEquals("Galaxy S24 Ultra", ModelSpecs.find("SM-S928U1")?.name)
}
