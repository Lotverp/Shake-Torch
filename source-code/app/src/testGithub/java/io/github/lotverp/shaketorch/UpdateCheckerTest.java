package io.github.lotverp.shaketorch;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class UpdateCheckerTest {

    @Test
    public void isValidReleaseUrl_acceptsOnlyRepoReleasesHttpsUrl() {
        assertTrue(UpdateChecker.isValidReleaseUrl("https://github.com/Lotverp/Shake-Torch/releases/tag/v2.3"));
        assertTrue(UpdateChecker.isValidReleaseUrl("HTTPS://github.com/Lotverp/Shake-Torch/releases/latest"));

        assertFalse(UpdateChecker.isValidReleaseUrl("http://github.com/Lotverp/Shake-Torch/releases/tag/v2.3"));
        assertFalse(UpdateChecker.isValidReleaseUrl("https://evil.example/Lotverp/Shake-Torch/releases/tag/v2.3"));
        assertFalse(UpdateChecker.isValidReleaseUrl("https://user@github.com/Lotverp/Shake-Torch/releases/tag/v2.3"));
        assertFalse(UpdateChecker.isValidReleaseUrl("https://github.com/OtherUser/OtherRepo/releases/tag/v2.3"));
        assertFalse(UpdateChecker.isValidReleaseUrl("javascript:alert(1)"));
        assertFalse(UpdateChecker.isValidReleaseUrl("https://"));
        assertFalse(UpdateChecker.isValidReleaseUrl(""));
        assertFalse(UpdateChecker.isValidReleaseUrl(null));
    }

    @Test
    public void isNewerVersion_comparesSemanticPartsAndHandlesPrerelease() {
        assertTrue(UpdateChecker.isNewerVersion("2.4", "2.3"));
        assertTrue(UpdateChecker.isNewerVersion("2.3.1", "2.3"));
        assertTrue(UpdateChecker.isNewerVersion("3.0", "2.9.9"));
        assertTrue(UpdateChecker.isNewerVersion("2.4-rc1", "2.3"));

        assertFalse(UpdateChecker.isNewerVersion("2.3", "2.3"));
        assertFalse(UpdateChecker.isNewerVersion("2.2", "2.3"));
        assertFalse(UpdateChecker.isNewerVersion("2.3.0", "2.3"));
        assertFalse(UpdateChecker.isNewerVersion("2.3-rc2", "2.3"));
        assertFalse(UpdateChecker.isNewerVersion("9999999999999999999", "2.3"));
    }
}
