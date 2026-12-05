package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class DisplayForegroundParserTest {
    private static final String DUMP = "  Display: mDisplayId=0 (organized)\n"
            + "    mCurrentFocus=Window{aaa u0 com.facebook.katana/.Main}\n"
            + "    mFocusedApp=ActivityRecord{aaa u0 com.facebook.katana/.Main t2}\n"
            + "  Display: mDisplayId=10 (organized)\n"
            + "    mCurrentFocus=null\n"
            + "    mFocusedApp=ActivityRecord{bbb u0 com.mobile.legends/.Game t3}\n";
    @Test public void isolatesDisplays() {
        assertEquals("com.facebook.katana", ForegroundDumpParser.parseDisplay(DUMP, 0));
        assertEquals("com.mobile.legends", ForegroundDumpParser.parseDisplay(DUMP, 10));
        assertEquals("", ForegroundDumpParser.parseDisplay(DUMP, 1));
    }
    @Test public void shadeDoesNotReplaceDisplayApp() {
        assertEquals("com.mobile.legends", ForegroundDumpParser.parseDisplay(
                DUMP.replace("mCurrentFocus=null", "mCurrentFocus=Window{ccc u0 com.android.systemui/.Shade}"), 10));
    }
}
