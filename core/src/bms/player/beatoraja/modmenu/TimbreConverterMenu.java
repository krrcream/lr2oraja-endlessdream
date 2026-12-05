package bms.player.beatoraja.modmenu;

import bms.player.beatoraja.audio.TimbreConverter;
import imgui.ImGui;
import imgui.flag.ImGuiCond;
import imgui.flag.ImGuiWindowFlags;
import imgui.type.ImBoolean;

import static bms.player.beatoraja.modmenu.ImGuiRenderer.*;

/**
 * Timbre Converter 窗口：选择音色转换效果并启用。
 */
public class TimbreConverterMenu {

    private static final String[] EFFECTS = {"STFT-SFV1 Chiptune"};

    private static int selected = 0;

    private static final ImBoolean ENABLED = new ImBoolean(false);

    public static void show(ImBoolean showFlag) {
        ImGui.setNextWindowPos(windowWidth * 0.44f + 300f, windowHeight * 0.02f + 280f, ImGuiCond.FirstUseEver);
        if (ImGui.begin("Timbre Converter", showFlag, ImGuiWindowFlags.AlwaysAutoResize)) {
            for (int i = 0; i < EFFECTS.length; i++) {
                if (ImGui.radioButton(EFFECTS[i], selected == i)) {
                    selected = i;
                }
            }
            ImGui.checkbox("Enable", ENABLED);
            TimbreConverter.setEnabled(ENABLED.get());
            ImGui.textDisabled("Applies to chart keysounds loaded after enabling.");
            ImGui.textDisabled("Takes effect on the next chart load; Quick Retry will not change.");
            ImGui.textDisabled("Loading is much slower while enabled (several seconds per song, longer on slow CPUs).");
            ImGui.textDisabled(">5 s audio is processed without Demucs stem separation.");
        }
        ImGui.end();
    }
}
