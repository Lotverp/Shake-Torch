package io.github.lotverp.shaketorch;

import android.content.Intent;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BootReceiverTest {

    @Test
    public void shouldStartOnBoot_onlyWhenActionAndBothFlagsMatch() {
        assertTrue(BootReceiver.shouldStartOnBoot(Intent.ACTION_BOOT_COMPLETED, true, true));

        assertFalse(BootReceiver.shouldStartOnBoot(Intent.ACTION_BOOT_COMPLETED, false, true));
        assertFalse(BootReceiver.shouldStartOnBoot(Intent.ACTION_BOOT_COMPLETED, true, false));
        assertFalse(BootReceiver.shouldStartOnBoot(Intent.ACTION_BOOT_COMPLETED, false, false));
        assertFalse(BootReceiver.shouldStartOnBoot("com.example.OTHER_ACTION", true, true));
        assertFalse(BootReceiver.shouldStartOnBoot(null, true, true));
    }
}
