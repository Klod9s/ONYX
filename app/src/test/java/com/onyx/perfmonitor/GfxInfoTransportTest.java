package com.onyx.perfmonitor;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.function.BooleanSupplier;
import org.junit.Test;
import org.mockito.MockedStatic;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/** Exercise the engine's actual shell adapters without starting Android services. */
public class GfxInfoTransportTest {
    private static final String PKG = "com.example.reader";
    private static final String COMMAND = "dumpsys -t 1 gfxinfo " + PKG + " framestats 2>/dev/null";
    private static final String REPLY = "---PROFILEDATA---\nFlags,IntendedVsync,FrameCompleted,\n";
    private final MonitoringEngine engine = mock(MonitoringEngine.class);

    private FpsDetector.Shell adapter(String name, Class<?>[] types, Object... args) throws Exception {
        Method factory = MonitoringEngine.class.getDeclaredMethod(name, types);
        factory.setAccessible(true);
        return (FpsDetector.Shell) factory.invoke(engine, args);
    }

    @Test public void rootRunsOnlyTheBoundedPackageCommand() throws Exception {
        Class<?> type = Class.forName(MonitoringEngine.class.getName() + "$RootShell");
        String expected = COMMAND + " | head -c " + (GfxInfoFallback.MAX_CHARS + 1);
        Object root = mock(type, invocation -> {
            assertEquals("exec", invocation.getMethod().getName());
            assertEquals(expected, invocation.getArgument(0));
            return REPLY;
        });
        FpsDetector.Shell shell = adapter("rootFpsShell", new Class<?>[]{type, long.class}, root, 1L);
        assertEquals("", shell.gfxInfo("a;id"));
        assertEquals(REPLY, shell.gfxInfo(PKG));
        assertEquals(1, mockingDetails(root).getInvocations().size());
    }

    @Test public void shizukuReachesTheBoundedCommandRunner() throws Exception {
        ShizukuShellService service = mock(ShizukuShellService.class);
        when(service.getGfxInfo(anyString())).thenCallRealMethod();
        FpsDetector.Shell shell = adapter("shizukuFpsShell",
                new Class<?>[]{IOnyxUserService.class, long.class}, service, 1L);
        try (MockedStatic<ShizukuShellService> runner = mockStatic(ShizukuShellService.class)) {
            runner.when(() -> ShizukuShellService.run(new String[]{"sh", "-c", COMMAND},
                    2, GfxInfoFallback.MAX_CHARS)).thenReturn(REPLY);
            assertEquals("", shell.gfxInfo("x\ny"));
            assertEquals(REPLY, shell.gfxInfo(PKG));
            runner.verify(() -> ShizukuShellService.run(new String[]{"sh", "-c", COMMAND},
                    2, GfxInfoFallback.MAX_CHARS));
            runner.verifyNoMoreInteractions();
        }
    }

    @Test public void wirelessAdbRoutesThroughChannelAndHelperWithTheSamePackage() throws Exception {
        Object token = new Object();
        WirelessAdbBackend backend = mock(WirelessAdbBackend.class);
        Field field = MonitoringEngine.class.getDeclaredField("wadb");
        field.setAccessible(true);
        field.set(engine, backend);
        WadbOfflineClient client = mock(WadbOfflineClient.class);
        WirelessAdbHelperChannel channel = new WirelessAdbHelperChannel(client, () -> false);
        ShizukuShellService service = mock(ShizukuShellService.class);
        when(service.getGfxInfo(PKG)).thenReturn(REPLY);
        when(client.read(anyString())).thenAnswer(call -> {
            String command = call.getArgument(0);
            assertEquals("WG\t" + PKG, command);
            assertTrue(WadbOfflineMain.valid(command));
            assertTrue(WadbLegacyQuery.handles(command));
            return RootMetricsHelper.handle(service, command, null);
        });
        when(backend.read(same(token), any(BooleanSupplier.class), any())).thenAnswer(call -> {
            WirelessAdbBackend.Read<?> read = call.getArgument(2);
            return read.get(channel);
        });
        FpsDetector.Shell shell = adapter("wadbFpsShell",
                new Class<?>[]{long.class, Object.class, OverlayMetricsStore.DisplayScope.class},
                1L, token, OverlayMetricsStore.displayScope());
        assertEquals(REPLY, shell.gfxInfo(PKG));
        verify(service).getGfxInfo(PKG);
        assertThrows(WadbRequestPolicy.LocalRejection.class, () -> channel.gfxInfo("x\ty"));
        verify(client).read("WG\t" + PKG);
        verifyNoMoreInteractions(client);
    }
}
