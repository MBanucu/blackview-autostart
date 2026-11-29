package io.github.mbanucu.blackviewautostart;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Device-free tests for the boot-record parse: never ran, before unlock, after
 * unlock, and the unreadable/malformed store the record must not hide.
 */
public class BootRecordTest {

    @Test
    public void neverRanMeansNoRecord() {
        BootStart.Record record = BootRecord.read(source(-1, 0, false, 0));

        assertFalse(record.seen);
        assertEquals(0, record.delayMs);
        assertEquals(0, record.wallMs);
        assertFalse(record.beforeUnlock);
        assertEquals(0, record.signals);
        assertEquals("no boot broadcast recorded", record.toString());
    }

    @Test
    public void neverRanDoesNotReadTheRestOfTheStore() {
        // 0.1.1 returned as soon as the elapsed key was negative. Keep that:
        // an unreadable wall/signals value must not matter to a never-ran record.
        BootRecord.Source onlyElapsed = new BootRecord.Source() {
            @Override
            public long elapsedMs() {
                return -1;
            }

            @Override
            public long wallMs() {
                throw new IllegalStateException("wall unreadable");
            }

            @Override
            public boolean beforeUnlock() {
                throw new IllegalStateException("unlock unreadable");
            }

            @Override
            public int signals() {
                throw new IllegalStateException("signals unreadable");
            }
        };

        assertFalse(BootRecord.read(onlyElapsed).seen);
    }

    @Test
    public void ranBeforeUnlock() {
        BootStart.Record record = BootRecord.read(source(27_000, 1_763_991_000_000L, true, 1));

        assertTrue(record.seen);
        assertEquals(27_000, record.delayMs);
        assertEquals(1_763_991_000_000L, record.wallMs);
        assertTrue(record.beforeUnlock);
        assertEquals(1, record.signals);
        assertTrue(record.toString().contains("(before unlock)"));
    }

    @Test
    public void ranAfterUnlock() {
        BootStart.Record record = BootRecord.read(source(238_000, 1_763_991_200_000L, false, 2));

        assertTrue(record.seen);
        assertEquals(238_000, record.delayMs);
        assertFalse(record.beforeUnlock);
        assertEquals(2, record.signals);
        assertFalse(record.toString().contains("(before unlock)"));
    }

    @Test
    public void anUnreadableStorePropagatesInsteadOfBecomingNotSeen() {
        BootRecord.Source unreadable = new BootRecord.Source() {
            @Override
            public long elapsedMs() {
                throw new IllegalStateException("prefs unreadable");
            }

            @Override
            public long wallMs() {
                return 0;
            }

            @Override
            public boolean beforeUnlock() {
                return false;
            }

            @Override
            public int signals() {
                return 0;
            }
        };

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> BootRecord.read(unreadable));
        assertEquals("prefs unreadable", thrown.getMessage());
    }

    @Test
    public void malformedValuesAreReturnedAsStored() {
        // A readable but nonsense record is still a seen record; the parser
        // does not invent a boot and does not silently repair the values.
        BootStart.Record record = BootRecord.read(source(1_000, 0, false, 0));

        assertTrue(record.seen);
        assertEquals(1_000, record.delayMs);
        assertEquals(0, record.wallMs);
        assertEquals(0, record.signals);
        assertEquals("boot signal at 1000 ms, signals=0", record.toString());
    }

    @Test
    public void elapsedZeroIsASeenBoot() {
        // Only a negative elapsed value is the never-ran sentinel.
        BootStart.Record record = BootRecord.read(source(0, 123, false, 1));

        assertTrue(record.seen);
        assertEquals(0, record.delayMs);
    }

    private static BootRecord.Source source(final long elapsed, final long wall,
            final boolean beforeUnlock, final int signals) {
        return new BootRecord.Source() {
            @Override
            public long elapsedMs() {
                return elapsed;
            }

            @Override
            public long wallMs() {
                return wall;
            }

            @Override
            public boolean beforeUnlock() {
                return beforeUnlock;
            }

            @Override
            public int signals() {
                return signals;
            }
        };
    }
}
