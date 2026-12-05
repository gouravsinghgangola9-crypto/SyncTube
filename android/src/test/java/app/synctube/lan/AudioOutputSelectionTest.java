package app.synctube.lan;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class AudioOutputSelectionTest {
    private static final AudioOutputSelection.Device SPEAKER =
            new AudioOutputSelection.Device(1, "Phone speaker", false);
    private static final AudioOutputSelection.Device EARBUDS =
            new AudioOutputSelection.Device(2, "Earbuds", true);
    private static final AudioOutputSelection.Device OTHER_BLUETOOTH =
            new AudioOutputSelection.Device(3, "Bluetooth headset", true);
    private static final List<AudioOutputSelection.Device> SPEAKER_ONLY = Collections.singletonList(SPEAKER);
    private static final List<AudioOutputSelection.Device> BOTH = Arrays.asList(SPEAKER, EARBUDS);

    private final AudioOutputSelection selection = new AudioOutputSelection();

    @Test
    public void automaticUsesSpeakerThenBluetoothAndFallsBackOnDisconnect() {
        selection.update(SPEAKER_ONLY);
        assertEquals(SPEAKER, selection.target());
        selection.update(BOTH);
        assertEquals(EARBUDS, selection.target());
        selection.update(SPEAKER_ONLY);
        assertEquals(SPEAKER, selection.target());
    }

    @Test
    public void manualSpeakerStaysSelectedAcrossBluetoothChanges() {
        selection.choose(SPEAKER.id(), BOTH);
        assertEquals(SPEAKER, selection.target());
        selection.update(SPEAKER_ONLY);
        selection.update(BOTH);
        assertEquals(SPEAKER, selection.target());
        selection.choose(AudioOutputSelection.AUTOMATIC, BOTH);
        assertEquals(EARBUDS, selection.target());
    }

    @Test
    public void explicitBluetoothCanChangeDuringPlayback() {
        List<AudioOutputSelection.Device> available = Arrays.asList(SPEAKER, EARBUDS, OTHER_BLUETOOTH);
        selection.update(available);
        selection.choose(OTHER_BLUETOOTH.id(), available);
        assertEquals(OTHER_BLUETOOTH, selection.target());
        selection.choose(SPEAKER.id(), available);
        assertEquals(SPEAKER, selection.target());
        selection.choose(EARBUDS.id(), available);
        assertEquals(EARBUDS, selection.target());
    }

    @Test
    public void disconnectedManualDeviceRestoresAutomaticRouting() {
        selection.choose(EARBUDS.id(), BOTH);
        selection.update(SPEAKER_ONLY);
        assertEquals(AudioOutputSelection.AUTOMATIC, selection.choice());
        assertEquals(SPEAKER, selection.target());
        selection.update(Arrays.asList(SPEAKER, OTHER_BLUETOOTH));
        assertEquals(OTHER_BLUETOOTH, selection.target());
    }

    @Test
    public void devicesAreStableWhenAndroidReordersTheList() {
        selection.update(Arrays.asList(SPEAKER, EARBUDS, OTHER_BLUETOOTH));
        selection.update(Arrays.asList(SPEAKER, OTHER_BLUETOOTH, EARBUDS));
        assertEquals(EARBUDS, selection.target());
    }

    @Test
    public void unavailableChoiceAndEmptyRoutesNeverSelectAnUnknownDevice() {
        selection.choose(SPEAKER.id(), BOTH);
        selection.choose(99, BOTH);
        assertEquals(SPEAKER, selection.target());
        selection.update(Collections.emptyList());
        assertNull(selection.target());
    }

    @Test
    public void onlyTheRequestedSingleReportedRouteCanBecomeAudible() {
        assertTrue(AudioOutputSelection.confirmsExclusiveRoute(2, 2, 1));
        assertFalse(AudioOutputSelection.confirmsExclusiveRoute(2, 2, 2));
        assertFalse(AudioOutputSelection.confirmsExclusiveRoute(2, 1, 1));
        assertFalse(AudioOutputSelection.confirmsExclusiveRoute(2, 2, 0));
        assertFalse(AudioOutputSelection.confirmsExclusiveRoute(AudioOutputSelection.AUTOMATIC, 2, 1));
    }
}
