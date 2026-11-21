package bms.player.beatoraja.modmenu;

import bms.player.beatoraja.Version;
import bms.player.beatoraja.controller.Lwjgl3ControllerManager;
import bms.player.beatoraja.ldj.LDJConversionOverlay;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.InputProcessor;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Graphics;
import com.badlogic.gdx.controllers.Controller;

import imgui.*;
import imgui.flag.*;
import imgui.gl3.ImGuiImplGl3;
import imgui.glfw.ImGuiImplGlfw;

import imgui.type.ImBoolean;
import org.lwjgl.glfw.GLFW;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Paths;


public class ImGuiRenderer {

    private static long windowHandle;

    public static int windowWidth;
    public static int windowHeight;

    private static ImGuiImplGlfw imGuiGlfw;
    private static ImGuiImplGl3 imGuiGl3;

    private static Lwjgl3ControllerManager manager;

    private static InputProcessor tmpProcessor;

    private static ImBoolean SHOW_MOD_MENU = new ImBoolean(false);
    private static ImBoolean SHOW_SPDP_CONVERT = new ImBoolean(false);
    private static ImBoolean SHOW_RANDOM_TRAINER = new ImBoolean(false);
    private static ImBoolean SHOW_FREQ_PLUS = new ImBoolean(false);
    private static ImBoolean SHOW_JUDGE_TRAINER = new ImBoolean(false);
    private static ImBoolean SHOW_GAUGE_TRAINER = new ImBoolean(false);
    private static ImBoolean SHOW_SONG_MANAGER = new ImBoolean(false);
    private static ImBoolean SHOW_DOWNLOAD_MENU = new ImBoolean(false);
    private static ImBoolean SHOW_SKIN_WIDGET_MANAGER = new ImBoolean(false);
    private static ImBoolean SHOW_PERFORMANCE_MONITOR = new ImBoolean(false);
    private static ImBoolean SHOW_SKIN_MENU = new ImBoolean(false);
    private static ImBoolean SHOW_MISC_SETTING = new ImBoolean(false);
    private static ImBoolean SHOW_CHART_RADAR_SETTINGS = new ImBoolean(false);


    public static void init() {
        Lwjgl3Graphics lwjglGraphics = ((Lwjgl3Graphics) Gdx.graphics);

        imGuiGlfw = new ImGuiImplGlfw();
        imGuiGl3 = new ImGuiImplGl3();
        manager = new Lwjgl3ControllerManager();

        windowHandle = lwjglGraphics.getWindow().getWindowHandle();
        windowWidth = lwjglGraphics.getWidth();
        windowHeight = lwjglGraphics.getHeight();

        ImGui.createContext();
        ImGuiIO io = ImGui.getIO();
        io.setIniFilename("layout.ini");
        io.getFonts().addFontDefault();

        final ImFontGlyphRangesBuilder rangesBuilder = new ImFontGlyphRangesBuilder(); // Glyphs ranges provide
        rangesBuilder.addRanges(io.getFonts().getGlyphRangesDefault());
        rangesBuilder.addRanges(io.getFonts().getGlyphRangesCyrillic());
        rangesBuilder.addRanges(io.getFonts().getGlyphRangesJapanese());
        rangesBuilder.addRanges(FontAwesomeIcons._IconRange);
        // TODO: After ImGUI 1.92, manual glyph setup is no longer required. We can delete this garbage line after
        // ImGui-java has upgraded to 1.92 or above
        // This line is provided for "reverse difficult table lookup" feature. Because some difficult tables' symbol
        // is not baked in above glyph ranges, this line manually adds them into the ranges. Otherwise, the symbol
        // would be rendered as a '?' in ImGUI window.
        rangesBuilder.addText("☆★▽▼δ白黒◆◎縦≡田⇒●∽");

        // Font config for additional fonts
        // This is a natively allocated struct so don't forget to call destroy after atlas is built
        final ImFontConfig fontConfig = new ImFontConfig();
        fontConfig.setMergeMode(true);  // Enable merge mode to merge cyrillic, japanese and icons with default font

        final short[] glyphRanges = rangesBuilder.buildRanges();
        io.getFonts().addFontFromMemoryTTF(loadFromResources("skin/default/VL-Gothic-Regular.ttf"), 14, fontConfig, glyphRanges); // japanese glyphs
        io.getFonts().addFontFromMemoryTTF(loadFromClassPath("resources/fa-regular-400.ttf"), 14, fontConfig, glyphRanges);
        io.getFonts().addFontFromMemoryTTF(loadFromClassPath("resources/fa-solid-900.ttf"), 14, fontConfig, glyphRanges);
        io.getFonts().build();

        fontConfig.destroy();
        imGuiGlfw.init(windowHandle, true);
        imGuiGl3.init("#version 150");
    }

    public static void start() {
        if (tmpProcessor != null) {
           Gdx.input.setInputProcessor(tmpProcessor);
            tmpProcessor = null;
        }
        imGuiGl3.newFrame();
        imGuiGlfw.newFrame();
        ImGui.newFrame();
    }

    public static void render() {
        // 雷达窗口先画，让它待在最底层：F5 菜单、设置窗口与通知都盖在它上面
        ChartRadarMenu.renderOverlay();

        // Relative from top left corner, so 44% from the left, 2% from the top
        float relativeX = windowWidth * 0.44f;
        float relativeY = windowHeight * 0.02f;
        ImGui.setNextWindowPos(relativeX, relativeY, ImGuiCond.Once);

        if (SHOW_MOD_MENU.get()) {
            ImGui.begin("Endless Dream", ImGuiWindowFlags.AlwaysAutoResize);

            ChartRadarMenu.renderEnableCheckbox();
            ImGui.checkbox("Show Chart Radar Settings", SHOW_CHART_RADAR_SETTINGS);
            ImGui.checkbox("Show SPDP Convert Window", SHOW_SPDP_CONVERT);
            ImGui.checkbox("Show Rate Modifier Window", SHOW_FREQ_PLUS);
            ImGui.checkbox("Show Random Trainer Window", SHOW_RANDOM_TRAINER);
            ImGui.checkbox("Show Judge Trainer Window", SHOW_JUDGE_TRAINER);
            ImGui.checkbox("Show Gauge Trainer Window", SHOW_GAUGE_TRAINER);
            if (ImGui.checkbox("Show Skin Configuration Window", SHOW_SKIN_MENU)) { SkinMenu.invalidate(); }
            ImGui.checkbox("Show Skin Widget Manager Window", SHOW_SKIN_WIDGET_MANAGER);
            ImGui.checkbox("Show Song Manager Window", SHOW_SONG_MANAGER);
            ImGui.checkbox("Show Download Tasks Window", SHOW_DOWNLOAD_MENU);
            if (ImGui.checkbox("Show Performance Monitor Window", SHOW_PERFORMANCE_MONITOR) &&
                SHOW_PERFORMANCE_MONITOR.get()) {
                PerformanceMonitor.reloadEventTree();
            }
            ImGui.checkbox("Show Misc Setting Window", SHOW_MISC_SETTING);

            if (SHOW_SPDP_CONVERT.get()) {
                SPDPConvertMenu.show(SHOW_SPDP_CONVERT);
            }
            if (SHOW_FREQ_PLUS.get()) {
                FreqTrainerMenu.show(SHOW_FREQ_PLUS);
            }
            if (SHOW_RANDOM_TRAINER.get()) {
                RandomTrainerMenu.show(SHOW_RANDOM_TRAINER);
            }
            if (SHOW_JUDGE_TRAINER.get()) {
                JudgeTrainerMenu.show(SHOW_JUDGE_TRAINER);
            }
            if (SHOW_GAUGE_TRAINER.get()) {
                GaugeTrainerMenu.show(SHOW_GAUGE_TRAINER);
            }
            if (SHOW_SONG_MANAGER.get()) {
                SongManagerMenu.show(SHOW_SONG_MANAGER);
            }
            // TODO: This menu should based on config. Should not be rendered if user doesn't flag the http download feature
            if (SHOW_DOWNLOAD_MENU.get()) {
                DownloadTaskMenu.show(SHOW_DOWNLOAD_MENU);
            }
            if (SHOW_SKIN_WIDGET_MANAGER.get()) {
                SkinWidgetManager.focus = true;
                SkinWidgetManager.show(SHOW_SKIN_WIDGET_MANAGER);
            } else {
                SkinWidgetManager.focus = false;
            }
            if (SHOW_PERFORMANCE_MONITOR.get()) {
                PerformanceMonitor.show(SHOW_PERFORMANCE_MONITOR);
            }
            if (SHOW_SKIN_MENU.get()) {
                SkinMenu.show(SHOW_SKIN_MENU);
            }
            if (SHOW_MISC_SETTING.get()) {
                MiscSettingMenu.show(SHOW_MISC_SETTING);
            }

            if (ImGui.treeNode("Endless Dream Debug Information")) {
                float axis;

                ImGui.text("Commit hash: " + Version.getGitCommitHash());
                ImGui.text("GLFW version: " + GLFW.glfwGetVersionString());
                for (Controller con : manager.getControllers()) {
                    ImGui.text("Controller Name: " + con.getName());
                    ImGui.text("Axis: " + con.getAxis(0));
                }
                ImGui.treePop();
            }
            ImGui.end();
        }

        // 设置窗口独立于 F5 菜单渲染，这样雷达窗口上的齿轮在菜单关闭时也能把它叫出来
        if (SHOW_CHART_RADAR_SETTINGS.get()) {
            ChartRadarMenu.show(SHOW_CHART_RADAR_SETTINGS);
        }

        // 谱面窗口是普通窗口，放在通知之前，让提示盖在它上面
        ChartViewer.render();
        ImGuiNotify.renderNotifications();
        LDJConversionOverlay.render();
    }


    public static void end() {
        ImGui.render();
        imGuiGl3.renderDrawData(ImGui.getDrawData());

        if (ImGui.getIO().getWantCaptureKeyboard()
                || ImGui.getIO().getWantCaptureMouse()) {
            tmpProcessor = Gdx.input.getInputProcessor();
            Gdx.input.setInputProcessor(null);
        }
    }

    public static void dispose() {
        imGuiGl3.shutdown();
        imGuiGl3 = null;
        imGuiGlfw.shutdown();
        imGuiGlfw = null;
        ImGui.destroyContext();
    }

    public static Boolean getShowModMenu() {
        return SHOW_MOD_MENU.get();
    }

    public static void toggleMenu() {
        SHOW_MOD_MENU.set(!SHOW_MOD_MENU.get());
        if (!SHOW_MOD_MENU.get()) {
            // 设置窗口跟随 F5 开关，关闭菜单时一起收起
            SHOW_CHART_RADAR_SETTINGS.set(false);
        }
    }

    /** 雷达窗口右上角的齿轮用它打开设置窗口 */
    public static void setChartRadarSettingsVisible(boolean visible) {
        SHOW_CHART_RADAR_SETTINGS.set(visible);
    }

    public static void helpMarker(String desc) {
        ImGui.textDisabled("(?)");
        if (ImGui.isItemHovered()) {
            ImGui.beginTooltip();
            ImGui.pushTextWrapPos(ImGui.getFontSize() * 35.0f);
            ImGui.textUnformatted(desc);
            ImGui.popTextWrapPos();
            ImGui.endTooltip();
        }

    }

    private static byte[] loadFromClassPath(String name) {
        try (InputStream is = ImGuiRenderer.class.getClassLoader().getResourceAsStream(name)) {
            return is.readAllBytes();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static byte[] loadFromResources(String name) {
        try {
            return Files.readAllBytes(Gdx.files.internal(name).file().toPath());
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

}
