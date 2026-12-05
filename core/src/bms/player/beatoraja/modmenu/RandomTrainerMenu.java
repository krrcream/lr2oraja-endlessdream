package bms.player.beatoraja.modmenu;

import imgui.ImColor;
import imgui.ImGui;
import imgui.flag.*;
import imgui.type.ImBoolean;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;

import static bms.player.beatoraja.modmenu.ImGuiRenderer.*;

public class RandomTrainerMenu {
    private static ImBoolean RANDOM_TRAINER_ENABLED = new ImBoolean(false);

    private static ImBoolean BLACK_WHITE_RANDOM_PERMUTATION = new ImBoolean(false);

    private static ArrayList<String> LANE_ORDER = new ArrayList<>(Arrays.asList("1","2","3","4","5","6","7"));

    private static ImBoolean DP_MODE = new ImBoolean(false);

    /** DP 右侧（2P）使用的车道顺序，只在 DP 开关打开时显示和生效。 */
    private static ArrayList<String> LANE_ORDER_2 = new ArrayList<>(Arrays.asList("1","2","3","4","5","6","7"));

    private static final ImBoolean TRACK_RAN_WHEN_DISABLED = new ImBoolean(false);


    public static void show(ImBoolean showRandomTrainer) {
        float relativeX = windowWidth * 0.455f;
        float relativeY = windowHeight * 0.04f;
        ImGui.setNextWindowPos(relativeX, relativeY, ImGuiCond.FirstUseEver);

        if(ImGui.begin("Random Trainer", showRandomTrainer, ImGuiWindowFlags.AlwaysAutoResize)) {
            // Update key display when tracking random
            if (TRACK_RAN_WHEN_DISABLED.get() && !RandomTrainer.getRandomHistory().isEmpty()) {
                String lastRan = RandomTrainer.getRandomHistory().getFirst().getRandom();
                changeLaneOrder(lastRan);
            }

            if (BLACK_WHITE_RANDOM_PERMUTATION.get()) {
                RandomTrainer.setBlackWhitePermute(true);
            } else {
                RandomTrainer.setBlackWhitePermute(false);
            }

            // Key display
            dragAndDropKeyDisplay();
            //ImGui.newLine();

            // Random History
            randomHistory();
            ImGui.newLine();

            // Controls
            ImGui.text("Controls");

            ImGui.indent();
            ImGui.checkbox("Trainer Enabled", RANDOM_TRAINER_ENABLED);
            ImGui.sameLine();
            helpMarker("When enabled the RANDOM play option will produce the selected random until disabled.\n\nThe selected random can be changed and the trainer toggled on or off between quick retries without needing to return to song select");
            ImGui.checkbox("Track Current Random", TRACK_RAN_WHEN_DISABLED);
            ImGui.sameLine();
            helpMarker("While the trainer is disabled this option will update the key display to reflect the current random");
            ImGui.checkbox("Black/White Random Select", BLACK_WHITE_RANDOM_PERMUTATION);
            ImGui.unindent();

            ImGui.newLine();
            if (ImGui.button("Mirror")) {
                mirrorLaneOrder();
            }
            ImGui.sameLine();
            if (ImGui.button("Shift Left")) {
                shiftLeftLaneOrder();
            }
            ImGui.sameLine();
            if (ImGui.button("Shift Right")) {
                shiftRightLaneOrder();
            }

            RandomTrainer.setActive(RANDOM_TRAINER_ENABLED.get());
            RandomTrainer.setDpMode(DP_MODE.get());
            if (RANDOM_TRAINER_ENABLED.get()) {
                String currentUILaneOrder = String.join("", LANE_ORDER);
                if (currentUILaneOrder != RandomTrainer.getLaneOrder()) {
                    RandomTrainer.setLaneOrder(currentUILaneOrder);
                }
                if (DP_MODE.get()) {
                    String currentUILaneOrder2 = String.join("", LANE_ORDER_2);
                    if (currentUILaneOrder2 != RandomTrainer.getLaneOrder2()) {
                        RandomTrainer.setLaneOrder2(currentUILaneOrder2);
                    }
                }
            }
        }
        ImGui.end();
    }

    private static void randomHistory() {
        if (ImGui.treeNode("Random History")) {
            ImGui.sameLine();
            helpMarker("Double click the contents of a row to select it as the current random");
            int flags = ImGuiTableFlags.ScrollY | ImGuiTableFlags.RowBg | ImGuiTableFlags.BordersOuter | ImGuiTableFlags.Resizable | ImGuiTableFlags.SizingStretchSame;

            float outer_size = ImGui.getTextLineHeightWithSpacing() * 8;
            if (ImGui.beginTable("RanTrainerLaneOrderHistory", 2, flags, 0, outer_size)) {

                ImGui.tableSetupScrollFreeze(0, 1);
                ImGui.tableSetupColumn("Song Title");
                ImGui.tableSetupColumn("Random");
                ImGui.tableHeadersRow();

                RandomTrainer.getRandomHistory().forEach(entry -> {
                    ImGui.tableNextRow();
                    for (int col = 0; col < 2; col++) {
                        ImGui.tableSetColumnIndex(col);
                        if (col % 2 == 0) {
                            ImGui.text(entry.getTitle());
                        } else {
                            ImGui.text(entry.getRandom());
                        }
                        if(ImGui.isItemHovered()) {
                            ImGui.tableSetBgColor(ImGuiTableBgTarget.CellBg, ImColor.rgb(110, 90, 20));
                            if (ImGui.isMouseDoubleClicked(0)) {
                                changeLaneOrder(entry.getRandom());
                            }
                        }
                    }
                });
                ImGui.endTable();
            }

            ImGui.treePop();
        }
    }

    private static void dragAndDropKeyDisplay() {
        ImGui.checkbox("DP", DP_MODE);
        ImGui.sameLine();
        helpMarker("Show a second 1-7 row for DP. The left row drives the 1P side and the right row drives the 2P side.\n\n"
                + "Only BEAT-14K charts are affected, and only when the play option is RANDOM.");

        ImGui.text("Random Select");
        ImGui.sameLine();
//        ImGui.pushStyleColor(ImGuiCol.Text, ImColor.rgb(196,196,196));
//        ImGui.text("(drag and drop to reorder lanes)");
//        ImGui.popStyleColor();
        helpMarker("Drag and drop to reorder lanes, right click to toggle random.");
        ImGui.newLine();
        if (DP_MODE.get()) {
            ImGui.text("1P");
            drawLaneRow(LANE_ORDER, 0);
            ImGui.newLine();
            ImGui.text("2P");
            drawLaneRow(LANE_ORDER_2, 1);
        } else {
            drawLaneRow(LANE_ORDER, 0);
        }
    }

    /** 画一行 1-7 车道按钮；row 用来隔离两行之间的控件 ID 和拖放载荷。 */
    private static void drawLaneRow(ArrayList<String> laneOrder, int row) {
        for(int i = 0; i < laneOrder.size(); i++) {
            ImGui.pushID(row);
            ImGui.pushID(i);
            ImGui.sameLine();
            boolean toRandom = RandomTrainer.isLaneToRandom(laneOrder.get(i).charAt(0));
            if (toRandom) {
                ImGui.pushStyleColor(ImGuiCol.Button, ImColor.rgb(180,100,140));
                ImGui.pushStyleColor(ImGuiCol.Text, ImColor.rgb(230,230,230));
            } else if (Integer.parseInt(laneOrder.get(i)) % 2 == 0) {
                ImGui.pushStyleColor(ImGuiCol.Button, ImColor.rgb(0,0,139));
                ImGui.pushStyleColor(ImGuiCol.Text, ImColor.rgb(230,230,230));
            } else {
                ImGui.pushStyleColor(ImGuiCol.Button, ImColor.rgb(230,230,230));
                ImGui.pushStyleColor(ImGuiCol.Text, ImColor.rgb(49,49,49));
            }
            if (BLACK_WHITE_RANDOM_PERMUTATION.get()) {
                ImGui.button("", 50, 80);
            } else if (toRandom) {
                ImGui.button("?", 50, 80);
            } else {
                ImGui.button(laneOrder.get(i), 50, 80);
            }

            ImGui.popStyleColor(2);

            final String payloadType = "RT_LANE_MEMBER_" + row;
            if (ImGui.beginDragDropSource(ImGuiDragDropFlags.None)) {
                ImGui.setDragDropPayload(payloadType, (Object) i);
                ImGui.endDragDropSource();
            }
            if (ImGui.beginDragDropTarget()) {
                if (ImGui.acceptDragDropPayload(payloadType, Integer.class) != null) {
                    int payload_i = ImGui.acceptDragDropPayload(payloadType);

                    Collections.swap(laneOrder, i, payload_i);
                }

                ImGui.endDragDropTarget();
            }
            if (ImGui.isItemClicked(1)) {
                if (toRandom) {
                    RandomTrainer.removeLaneToRandom(laneOrder.get(i).charAt(0));
                } else {
                    RandomTrainer.setLaneToRandom(laneOrder.get(i).charAt(0));
                }
            }
            ImGui.popID();
            ImGui.popID();

        }
    }

    private static void changeLaneOrder(String random) {
        applyLaneOrder(LANE_ORDER, random);
        if (DP_MODE.get()) {
            applyLaneOrder(LANE_ORDER_2, random);
        }
    }

    private static void applyLaneOrder(ArrayList<String> laneOrder, String random) {
        for (int i = 0; i < laneOrder.size(); i++) {
            laneOrder.set(i, String.valueOf(random.charAt(i)));
        }
    }

    private static String getLaneOrder() {
        return String.join("", LANE_ORDER);
    }

    private static String getLaneOrder2() {
        return String.join("", LANE_ORDER_2);
    }

    /**
     * 1234567 -> 7654321
     */
    public static void mirrorLaneOrder() {
        applyLaneOrder(LANE_ORDER, new StringBuilder(getLaneOrder()).reverse().toString());
        if (DP_MODE.get()) {
            applyLaneOrder(LANE_ORDER_2, new StringBuilder(getLaneOrder2()).reverse().toString());
        }
    }

    /**
     * 1234567 -> 2345671
     *  |----| -> |----|
     */
    public static void shiftLeftLaneOrder() {
        String s = getLaneOrder();
        applyLaneOrder(LANE_ORDER, s.substring(1) + s.charAt(0));
        if (DP_MODE.get()) {
            String s2 = getLaneOrder2();
            applyLaneOrder(LANE_ORDER_2, s2.substring(1) + s2.charAt(0));
        }
    }

    /**
     * 1234567 -> 7123456
     * |----|  ->  |----|
     */
    public static void shiftRightLaneOrder() {
        String s = getLaneOrder();
        applyLaneOrder(LANE_ORDER, s.charAt(s.length() - 1) + s.substring(0, s.length() - 1));
        if (DP_MODE.get()) {
            String s2 = getLaneOrder2();
            applyLaneOrder(LANE_ORDER_2, s2.charAt(s2.length() - 1) + s2.substring(0, s2.length() - 1));
        }
    }
}
