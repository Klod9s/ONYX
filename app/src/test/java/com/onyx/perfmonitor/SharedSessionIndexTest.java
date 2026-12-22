package com.onyx.perfmonitor;

import android.content.Context;
import android.content.SharedPreferences;
import com.onyx.perfmonitor.SharedSessionProvider.IndexFormat;
import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class SharedSessionIndexTest {
    private static final String ID="session_2026-12-21_15-01-00.csv";

    @Test public void onlyExactIndexShapesAreAccepted(){
        assertSame(IndexFormat.BASIC,IndexFormat.requested(null));
        assertSame(IndexFormat.BASIC,IndexFormat.requested(new String[]{"session_id","modified_ms","size_bytes"}));
        assertSame(IndexFormat.LABELED,IndexFormat.requested(new String[]{"session_id","modified_ms","size_bytes","display_name"}));
        assertSame(IndexFormat.GROUPED,IndexFormat.requested(new String[]{"session_id","modified_ms","size_bytes","display_name","group_name"}));
        assertThrows(IllegalArgumentException.class,()->IndexFormat.requested(new String[]{"group_name"}));
        assertThrows(IllegalArgumentException.class,()->IndexFormat.requested(
                new String[]{"session_id","modified_ms","size_bytes","group_name","display_name"}));
    }

    @Test public void groupFollowsStableIdWithoutWritingOrChangingLegacyRows(){
        Context context=mock(Context.class);
        SharedPreferences meta=mock(SharedPreferences.class);
        when(context.getSharedPreferences("session_meta",Context.MODE_PRIVATE)).thenReturn(meta);
        when(meta.getString(ID+".label","")).thenReturn("Game");
        when(meta.getString(ID+".group","")).thenReturn("  MLBB ","Other","");
        assertEquals(Arrays.asList(ID,10L,20L),Arrays.asList(IndexFormat.BASIC.row(context,ID,10,20)));
        assertEquals(Arrays.asList(ID,10L,20L,"Game"),Arrays.asList(IndexFormat.LABELED.row(context,ID,10,20)));
        verify(meta,never()).getString(ID+".group","");
        for(String group:new String[]{"MLBB","Other",""})
            assertEquals(Arrays.asList(ID,10L,20L,"Game",group),Arrays.asList(IndexFormat.GROUPED.row(context,ID,10,20)));
        verify(meta,never()).edit();
    }

    @Test public void invalidGroupPreferenceDoesNotHideRecording(){
        Context context=mock(Context.class);
        SharedPreferences meta=mock(SharedPreferences.class);
        when(context.getSharedPreferences("session_meta",Context.MODE_PRIVATE)).thenReturn(meta);
        when(meta.getString(ID+".group","")).thenThrow(ClassCastException.class);
        assertEquals("",IndexFormat.GROUPED.row(context,ID,10,20)[4]);
    }
}
