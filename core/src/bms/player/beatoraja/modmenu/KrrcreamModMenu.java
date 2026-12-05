package bms.player.beatoraja.modmenu;

import imgui.ImGui;
import imgui.flag.ImGuiCond;
import imgui.flag.ImGuiWindowFlags;
import imgui.type.ImBoolean;

/**
 * F5 菜单的 krrcream mod 汇总窗口，把原本散在主菜单里的功能开关收进一个弹窗。
 */
public class KrrcreamModMenu {

    /** 主菜单的总开关；窗口标题栏的关闭按钮也写这个状态。 */
    static final ImBoolean SHOW_KRRCREAM_MOD = new ImBoolean(false);

    public static void show() {
        // 默认落在 F5 主菜单右侧，避免和主菜单重叠；之后沿用玩家拖动后的位置
        ImGui.setNextWindowPos(ImGuiRenderer.windowWidth * 0.44f + 300.0f,
                ImGuiRenderer.windowHeight * 0.02f, ImGuiCond.FirstUseEver);
        if (ImGui.begin("krrcream mod", SHOW_KRRCREAM_MOD, ImGuiWindowFlags.AlwaysAutoResize)) {
            ChartRadarMenu.renderEnableCheckbox();
            ImGui.checkbox("Show Chart Radar Settings", ImGuiRenderer.SHOW_CHART_RADAR_SETTINGS);
            ImGui.checkbox("Show SPDP Convert Window", ImGuiRenderer.SHOW_SPDP_CONVERT);
            ImGui.checkbox("Show Rate Modifier Window", ImGuiRenderer.SHOW_FREQ_PLUS);
            ImGui.checkbox("Show Random Trainer Window", ImGuiRenderer.SHOW_RANDOM_TRAINER);
            ImGui.checkbox("Show Judge Trainer Window", ImGuiRenderer.SHOW_JUDGE_TRAINER);
            ImGui.checkbox("Show Gauge Trainer Window", ImGuiRenderer.SHOW_GAUGE_TRAINER);
            ImGui.checkbox("Show Timbre Converter Window", ImGuiRenderer.SHOW_TIMBRE_CONVERTER);
        }
        ImGui.end();
    }
}
