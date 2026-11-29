package io.github.mbanucu.blackviewautostart;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Device-free tests for the caller's label: it is used trimmed and as given,
 * and a missing or blank label has a named stop instead of a screen walk that
 * taps nothing.
 */
public class TargetTest {

    @Test
    public void theCallerLabelIsTrimmedButOtherwiseKept() {
        Target target = Target.parse("  Phone link proxy \t");

        assertNotNull(target);
        assertEquals("Phone link proxy", target.label);
    }

    @Test
    public void caseAndInternalSpacingAreNotChanged() {
        Target target = Target.parse(" Phone  Link Proxy ");

        assertNotNull(target);
        assertEquals("Phone  Link Proxy", target.label);
    }

    @Test
    public void aNullLabelHasNoTarget() {
        assertNull(Target.parse(null));
    }

    @Test
    public void anEmptyLabelHasNoTarget() {
        assertNull(Target.parse(""));
    }

    @Test
    public void aWhitespaceOnlyLabelHasNoTarget() {
        assertNull(Target.parse(" \t\n\r "));
    }

    @Test
    public void aMissingRowUsesTheNamedNotFoundLog() {
        assertEquals("Phone link proxy=not found", Target.notFound("Phone link proxy"));
    }

    @Test
    public void aRowWithoutASwitchUsesTheNamedNoSwitchLog() {
        assertEquals("Phone link proxy=no switch", Target.noSwitch("Phone link proxy"));
    }

    @Test
    public void theLibraryDoesNotAskForQueryAllPackages() throws IOException {
        // The label is resolved against the visible screen; an installed-app
        // scan would need QUERY_ALL_PACKAGES and is not part of this API.
        File manifest = new File("src/main/AndroidManifest.xml");
        if (!manifest.isFile()) {
            manifest = new File("lib/src/main/AndroidManifest.xml");
        }
        assertTrue("library manifest not found at " + manifest.getAbsolutePath(),
                manifest.isFile());
        String xml = new String(Files.readAllBytes(manifest.toPath()),
                StandardCharsets.UTF_8);
        assertFalse(xml.contains("QUERY_ALL_PACKAGES"));
    }
}
