package com.onyx.perfmonitor;
import org.junit.Test;
import static org.junit.Assert.*;
public class AppBackupTest {
    @Test public void dependenciesAreIncludedWithoutMutatingSelection() {
        boolean[] request = {true,false,false,false,false,false};
        assertArrayEquals(new boolean[]{true,true,true,false,false,false}, AppBackup.dependencies(request));
        assertFalse(request[1]);
        assertArrayEquals(new boolean[]{false,true,true,true,false,false},
                AppBackup.dependencies(new boolean[]{false,false,false,true,false,false}));
        assertArrayEquals(new boolean[]{false,false,false,false,false,true},
                AppBackup.dependencies(new boolean[]{false,false,false,false,false,true}));
    }
}
