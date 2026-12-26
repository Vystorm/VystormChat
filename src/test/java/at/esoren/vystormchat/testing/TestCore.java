package at.esoren.vystormchat.testing;

import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import Vystorm.vystorm_core._coreMethods.dataStorage.DataStorageInterface;
import Vystorm.vystorm_core._uiMethods.autoGui.GuiInteface;
import Vystorm.vystorm_core.compat.CompatInterface;
import Vystorm.vystorm_core.panel.PanelsInterface;

/** A Core hub for tests without a server: its parts are Core's defaults, which delegate to the static classes. Runs on any thread with isolated fixtures. Internal, not API. */
public final class TestCore {
    private TestCore() {}

    /** Internal, not API. */
    public static API api() {
        API core = mock(API.class);
        GuiInteface gui = mock(GuiInteface.class);
        when(gui.panels()).thenReturn(PanelsInterface.DEFAULT);
        DataStorageInterface data = mock(DataStorageInterface.class);
        when(data.files()).thenReturn(AtomicFilesInterface.DEFAULT);
        when(data.yaml()).thenReturn(Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        when(core.compat()).thenReturn(new CompatInterface() {});
        when(core.gui()).thenReturn(gui);
        when(core.data()).thenReturn(data);
        return core;
    }
}
