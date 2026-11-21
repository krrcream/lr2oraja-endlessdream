package bms.player.beatoraja.modmenu;

import bms.model.BMSModel;
import bms.player.beatoraja.MainController;
import bms.player.beatoraja.MainState;
import bms.player.beatoraja.song.SongData;
import imgui.ImDrawList;
import imgui.ImGui;
import imgui.ImGuiIO;
import imgui.ImVec2;
import imgui.flag.ImGuiCond;
import imgui.flag.ImGuiMouseButton;
import imgui.flag.ImGuiWindowFlags;
import imgui.type.ImBoolean;
import imgui.type.ImInt;

/**
 * 游戏内谱面窗口：从选曲右键菜单打开，用 ImGui 直接画谱面，不依赖浏览器和 md5。
 *
 * <p>时间轴从下往上：第 1 小节在最底部，越往上看越靠后。默认按拍等距渲染，
 * 小节高度恒定、节奏型最好读；勾上 By time 后改为按微秒渲染，用于观察变速和 STOP。</p>
 *
 * <p>谱面来源是 {@link SongData#getBMSModel()}，选曲画面移动光标时由 readChart 写入。
 * LDJ 谱面要等转换完成才有模型，窗口会每帧重试并显示提示。</p>
 *
 * @author endlessdream
 */
public final class ChartViewer {

	private static final String WINDOW_LABEL = "Chart Viewer";

	private static final int WINDOW_FLAGS = ImGuiWindowFlags.NoCollapse | ImGuiWindowFlags.NoScrollbar
			| ImGuiWindowFlags.NoScrollWithMouse;

	/** 左侧标尺栏宽度：小节号与 BPM/STOP 标记 */
	private static final float GUTTER_WIDTH = 52f;

	private static final ImBoolean VISIBLE = new ImBoolean(false);
	private static final ImBoolean BY_TIME = new ImBoolean(false);
	private static final ImBoolean HIDE_EMPTY = new ImBoolean(false);

	private static final float[] ZOOM = new float[1];
	private static final ImInt JUMP_MEASURE = new ImInt(1);

	private static MainController main;
	private static SongData song;
	private static BMSModel cachedModel;
	private static ChartViewData data;

	/** 拍/像素与秒/像素两套视图状态，切换显示方式时各自保留 */
	private static float beatZoom = 18f;
	private static float timeZoom = 60f;
	private static float scrollBeat;
	private static long scrollMicro;

	/** 画布最后一帧的高度，供 Fit 使用 */
	private static float canvasHeight = 400f;
	private static boolean focusNext;

	private ChartViewer() {
	}

	/** 由 MainController 在 updateStateReferences 时注入 */
	public static void init(MainController mainController) {
		main = mainController;
	}

	/** 右键菜单入口：打开窗口并切到这首曲子 */
	public static void open(SongData target) {
		song = target;
		cachedModel = null;
		data = null;
		scrollBeat = 0;
		scrollMicro = 0;
		JUMP_MEASURE.set(1);
		BY_TIME.set(false);
		VISIBLE.set(true);
		focusNext = true;
	}

	/** 鼠标皿等场景需要知道窗口是否占用鼠标，与 F5 菜单同口径处理 */
	public static boolean isOpen() {
		return VISIBLE.get();
	}

	/** 每帧调用，放在 F5 菜单块之外 */
	public static void render() {
		if (!VISIBLE.get()) {
			return;
		}
		final MainState state = main != null ? main.getCurrentState() : null;
		if (state == null || MainController.getStateType(state) != MainState.MainStateType.MUSICSELECT) {
			close();
			return;
		}

		refreshData();
		if (focusNext) {
			ImGui.setNextWindowFocus();
			focusNext = false;
		}
		ImGui.setNextWindowSize(ImGuiRenderer.windowWidth * 0.92f, ImGuiRenderer.windowHeight * 0.88f,
				ImGuiCond.FirstUseEver);
		ImGui.setNextWindowPos(ImGuiRenderer.windowWidth * 0.04f, ImGuiRenderer.windowHeight * 0.06f,
				ImGuiCond.FirstUseEver);

		if (ImGui.begin(WINDOW_LABEL, VISIBLE, WINDOW_FLAGS)) {
			drawHeader();
			if (data == null) {
				ImGui.textWrapped(pendingMessage());
			} else {
				drawToolbar();
				ImGui.separator();
				drawChartArea();
			}
		}
		ImGui.end();

		if (!VISIBLE.get()) {
			close();
		}
	}

	private static void close() {
		VISIBLE.set(false);
		song = null;
		cachedModel = null;
		data = null;
	}

	private static void refreshData() {
		final BMSModel model = song != null ? song.getBMSModel() : null;
		if (model == cachedModel) {
			return;
		}
		cachedModel = model;
		data = model != null ? ChartViewData.build(model) : null;
		if (data != null) {
			scrollBeat = 0;
			scrollMicro = 0;
			JUMP_MEASURE.set(1);
			BY_TIME.set(false);
		}
	}

	private static String pendingMessage() {
		// 不直接引用 LDJ 侧的类，只看虚拟路径前缀，dev 侧也能编译
		final String path = song != null ? song.getPath() : null;
		if (path != null && path.startsWith("iidx://")) {
			return "谱面还没准备好：这首歌要等转换完成才能显示。转换进行中时窗口会自动刷新。";
		}
		return "谱面还没读入。请先把光标移到这首歌上，等谱面加载完再打开窗口。";
	}

	private static void drawHeader() {
		if (data == null) {
			ImGui.textDisabled("Loading chart...");
			return;
		}
		ImGui.textUnformatted(data.title);
		ImGui.sameLine();
		ImGui.textDisabled("[" + data.mode.hint + "]");
		ImGui.sameLine();
		ImGui.textDisabled("NOTES " + data.totalNotes + "   BPM " + bpmRange());
	}

	private static String bpmRange() {
		if (Math.abs(data.maxBpm - data.minBpm) < 0.01) {
			return formatBpm(data.minBpm);
		}
		return formatBpm(data.minBpm) + " - " + formatBpm(data.maxBpm);
	}

	private static String formatBpm(double bpm) {
		if (Math.abs(bpm - Math.rint(bpm)) < 1e-6) {
			return String.valueOf((long) Math.rint(bpm));
		}
		return String.format(java.util.Locale.ROOT, "%.2f", bpm);
	}

	private static void drawToolbar() {
		if (ImGui.checkbox("By time", BY_TIME)) {
			// 拍与秒两套坐标不通用，切换时回到开头，避免停在完全无关的位置
			scrollBeat = 0;
			scrollMicro = 0;
		}
		ImGui.sameLine();
		ImGui.checkbox("Hide empty lanes", HIDE_EMPTY);
		ImGui.sameLine();

		ZOOM[0] = BY_TIME.get() ? timeZoom : beatZoom;
		ImGui.setNextItemWidth(150f);
		if (BY_TIME.get()) {
			if (ImGui.sliderFloat("Zoom (px/s)", ZOOM, 5f, 300f)) {
				timeZoom = ZOOM[0];
			}
		} else if (ImGui.sliderFloat("Zoom (px/beat)", ZOOM, 1f, 64f)) {
			beatZoom = ZOOM[0];
		}

		ImGui.sameLine();
		if (ImGui.button("Fit")) {
			fitToHeight();
		}
		ImGui.sameLine();
		ImGui.setNextItemWidth(80f);
		if (ImGui.inputInt("Go to measure", JUMP_MEASURE)) {
			jumpToMeasure(JUMP_MEASURE.get());
		}
		if (ImGui.isItemHovered()) {
			ImGui.setTooltip("输入小节号后回车");
		}
		ImGui.sameLine();
		ImGui.textDisabled("wheel: scroll / Ctrl+wheel: zoom / drag: pan");
	}

	private static void drawChartArea() {
		final ImVec2 origin = ImGui.getCursorScreenPos();
		final ImVec2 avail = ImGui.getContentRegionAvail();
		final float width = Math.max(80f, avail.x);
		final float height = Math.max(80f, avail.y);
		canvasHeight = height;

		ImGui.invisibleButton("##chart-canvas", width, height);
		handleInput(origin.y, height);
		drawChart(origin.x, origin.y, width, height);
	}

	/** 画布底部是第 1 小节，往上是后续小节 */
	private static float yOf(float beat, long micro, float bottom) {
		if (BY_TIME.get()) {
			return bottom - (micro - scrollMicro) / 1_000_000f * timeZoom;
		}
		return bottom - (beat - scrollBeat) * beatZoom;
	}

	private static void handleInput(float top, float height) {
		final ImGuiIO io = ImGui.getIO();
		final float bottom = top + height;
		final float wheel = io.getMouseWheel();

		if (ImGui.isItemHovered() && wheel != 0f) {
			if (io.getKeyCtrl()) {
				zoomAtMouse(bottom, wheel);
			} else if (BY_TIME.get()) {
				scrollMicro = clampMicro(scrollMicro + (long) (wheel * 2_000_000L));
			} else {
				scrollBeat = clampBeat(scrollBeat + wheel * 2f);
			}
		}

		if (ImGui.isItemActive() && ImGui.isMouseDragging(ImGuiMouseButton.Left)) {
			final ImVec2 delta = ImGui.getMouseDragDelta(ImGuiMouseButton.Left);
			if (BY_TIME.get()) {
				scrollMicro = clampMicro(scrollMicro - (long) (delta.y / timeZoom * 1_000_000f));
			} else {
				scrollBeat = clampBeat(scrollBeat - delta.y / beatZoom);
			}
			ImGui.resetMouseDragDelta(ImGuiMouseButton.Left);
		}
	}

	private static void zoomAtMouse(float bottom, float wheel) {
		final float factor = wheel > 0 ? 1.12f : 1f / 1.12f;
		final float distance = Math.max(0f, bottom - ImGui.getMousePos().y);
		if (BY_TIME.get()) {
			final float microAtMouse = scrollMicro + distance / timeZoom * 1_000_000f;
			timeZoom = clamp(timeZoom * factor, 5f, 300f);
			scrollMicro = clampMicro((long) (microAtMouse - distance / timeZoom * 1_000_000f));
		} else {
			final float beatAtMouse = scrollBeat + distance / beatZoom;
			beatZoom = clamp(beatZoom * factor, 1f, 64f);
			scrollBeat = clampBeat(beatAtMouse - distance / beatZoom);
		}
	}

	private static float clampBeat(float beat) {
		return clamp(beat, -4f, data.maxBeat + 4f);
	}

	private static long clampMicro(long micro) {
		final long margin = 2_000_000L;
		return Math.max(-margin, Math.min(data.maxMicro + margin, micro));
	}

	private static float clamp(float value, float min, float max) {
		return value < min ? min : (value > max ? max : value);
	}

	private static void fitToHeight() {
		final float height = Math.max(80f, canvasHeight - 12f);
		if (BY_TIME.get()) {
			timeZoom = clamp(height / Math.max(1f, data.maxMicro / 1_000_000f + 1f), 5f, 300f);
			scrollMicro = 0;
		} else {
			beatZoom = clamp(height / Math.max(1f, data.maxBeat + 4f), 1f, 64f);
			scrollBeat = -2f;
		}
	}

	private static void jumpToMeasure(int number) {
		if (number < 1) {
			number = 1;
		}
		for (ChartViewData.MeasureMark mark : data.measures) {
			if (mark.number >= number) {
				if (BY_TIME.get()) {
					scrollMicro = Math.max(0L, mark.micro - 1_000_000L);
				} else {
					scrollBeat = mark.beat - 1f;
				}
				return;
			}
		}
	}

	private static void drawChart(float x0, float y0, float width, float height) {
		final ImDrawList drawList = ImGui.getWindowDrawList();
		final float bottom = y0 + height;
		drawList.pushClipRect(x0, y0, x0 + width, bottom, true);

		drawList.addRectFilled(x0, y0, x0 + width, bottom, ImGui.getColorU32(0.045f, 0.05f, 0.075f, 0.92f));

		final float chartLeft = x0 + GUTTER_WIDTH;
		final float chartWidth = Math.max(40f, width - GUTTER_WIDTH);
		final int blocks = data.blockStarts.length;

		final boolean[] visible = new boolean[data.displayLanes.length];
		final float[] blockWeight = new float[blocks];
		float totalVisible = 0f;
		int drawnBlocks = 0;
		for (int c = 0; c < visible.length; c++) {
			visible[c] = !HIDE_EMPTY.get() || data.laneUsed[c];
			if (visible[c]) {
				blockWeight[blockOf(c)] += data.laneWeights[c];
				totalVisible += data.laneWeights[c];
			}
		}
		for (float weight : blockWeight) {
			if (weight > 0f) {
				drawnBlocks++;
			}
		}

		// 双人谱中间留出一个皿的宽度：皿的权重是 1.4
		final float gap = drawnBlocks > 1
				? ChartViewData.SCRATCH_WEIGHT * chartWidth / (totalVisible + ChartViewData.SCRATCH_WEIGHT)
				: 0f;
		final float usableWidth = chartWidth - gap * Math.max(0, drawnBlocks - 1);

		final float[] left = new float[visible.length];
		final float[] right = new float[visible.length];
		float blockX = chartLeft;
		for (int b = 0; b < blocks; b++) {
			if (blockWeight[b] <= 0f) {
				continue;
			}
			final float blockWidth = usableWidth * blockWeight[b] / totalVisible;
			float cursor = blockX;
			for (int c = 0; c < visible.length; c++) {
				if (!visible[c] || blockOf(c) != b) {
					continue;
				}
				final float laneWidth = blockWidth * data.laneWeights[c] / blockWeight[b];
				left[c] = cursor;
				right[c] = cursor + laneWidth;
				cursor += laneWidth;
			}
			blockX += blockWidth + gap;
		}

		drawLaneBackgrounds(drawList, visible, left, right, y0, bottom);
		drawMeasureLines(drawList, chartLeft, chartWidth, y0, bottom);
		drawMarkers(drawList, chartLeft, y0, bottom);
		drawNotes(drawList, visible, left, right, y0, bottom);

		drawList.popClipRect();
	}

	private static int blockOf(int column) {
		int block = 0;
		for (int b = 0; b < data.blockStarts.length; b++) {
			if (data.blockStarts[b] <= column) {
				block = b;
			}
		}
		return block;
	}

	private static void drawLaneBackgrounds(ImDrawList drawList, boolean[] visible, float[] left, float[] right,
			float top, float bottom) {
		final int line = ImGui.getColorU32(1f, 1f, 1f, 0.06f);
		for (int c = 0; c < visible.length; c++) {
			if (!visible[c]) {
				continue;
			}
			final boolean scratch = data.mode.isScratchKey(data.displayLanes[c]);
			final int fill = scratch ? ImGui.getColorU32(0.22f, 0.07f, 0.11f, 0.45f)
					: ImGui.getColorU32(0.10f, 0.11f, 0.15f, 0.45f);
			drawList.addRectFilled(left[c], top, right[c], bottom, fill);
			drawList.addLine(right[c], top, right[c], bottom, line);
		}
	}

	private static void drawMeasureLines(ImDrawList drawList, float chartLeft, float chartWidth, float top,
			float bottom) {
		if (!BY_TIME.get() && beatZoom >= 26f) {
			drawBeatSubLines(drawList, chartLeft, chartWidth, top, bottom, 0.5f,
					ImGui.getColorU32(1f, 1f, 1f, 0.055f));
		}

		final int lineColor = ImGui.getColorU32(0.55f, 0.60f, 0.72f, 0.55f);
		final int textColor = ImGui.getColorU32(0.78f, 0.82f, 0.90f, 0.95f);
		for (int i = 0; i < data.measures.length; i++) {
			final ChartViewData.MeasureMark mark = data.measures[i];
			final float y = yOf(mark.beat, mark.micro, bottom);
			if (y < top - 1f || y > bottom + 1f) {
				continue;
			}
			drawList.addLine(chartLeft, y, chartLeft + chartWidth, y, lineColor);

			final String label = String.valueOf(mark.number);
			final float textWidth = ImGui.calcTextSize(label).x;
			drawList.addText(chartLeft - textWidth - 8f, y - ImGui.getFontSize() * 0.5f, textColor, label);

			if (!BY_TIME.get() && beatZoom >= 4f) {
				final float nextBeat = i + 1 < data.measures.length ? data.measures[i + 1].beat : data.maxBeat;
				for (float beat = mark.beat + 1f; beat < nextBeat - 0.01f; beat += 1f) {
					final float beatY = yOf(beat, mark.micro, bottom);
					drawList.addLine(chartLeft, beatY, chartLeft + chartWidth, beatY,
							ImGui.getColorU32(1f, 1f, 1f, 0.10f));
				}
			}
		}
	}

	private static void drawBeatSubLines(ImDrawList drawList, float chartLeft, float chartWidth, float top,
			float bottom, float step, int color) {
		for (int i = 0; i < data.measures.length; i++) {
			final ChartViewData.MeasureMark mark = data.measures[i];
			final float nextBeat = i + 1 < data.measures.length ? data.measures[i + 1].beat : data.maxBeat;
			for (float beat = mark.beat + step; beat < nextBeat - 0.01f; beat += step) {
				final float y = yOf(beat, mark.micro, bottom);
				if (y < top || y > bottom) {
					continue;
				}
				drawList.addLine(chartLeft, y, chartLeft + chartWidth, y, color);
			}
		}
	}

	private static void drawMarkers(ImDrawList drawList, float chartLeft, float top, float bottom) {
		for (ChartViewData.Marker marker : data.markers) {
			final float y = yOf(marker.beat, marker.micro, bottom);
			if (y < top || y > bottom) {
				continue;
			}
			final int color = marker.stop ? ImGui.getColorU32(1f, 0.72f, 0.30f, 0.95f)
					: ImGui.getColorU32(0.55f, 0.90f, 1f, 0.95f);
			drawList.addTriangleFilled(chartLeft - 3f, y - 4f, chartLeft - 3f, y + 4f, chartLeft - 9f, y, color);

			final float textWidth = ImGui.calcTextSize(marker.text).x;
			drawList.addRectFilled(chartLeft + 2f, y - 8f, chartLeft + 8f + textWidth, y + 8f,
					ImGui.getColorU32(0f, 0f, 0f, 0.55f), 3f);
			drawList.addText(chartLeft + 5f, y - 7f, color, marker.text);
		}
	}

	private static void drawNotes(ImDrawList drawList, boolean[] visible, float[] left, float[] right, float top,
			float bottom) {
		for (ChartViewData.NoteItem note : data.notes) {
			final int column = note.column;
			if (!visible[column]) {
				continue;
			}
			final float startY = yOf(note.startBeat, note.startMicro, bottom);
			final float endY = yOf(note.endBeat, note.endMicro, bottom);
			if (startY < top - 8f || endY > bottom + 8f) {
				continue;
			}

			final float x1 = left[column] + 1.5f;
			final float x2 = right[column] - 1.5f;
			if (x2 <= x1) {
				continue;
			}
			final float thickness = Math.min(7f, Math.max(2f, (x2 - x1) * 0.42f));

			if (note.type == ChartViewData.NOTE_LONG) {
				// 结束拍在更上方，y 更小，先取上下界再用
				final float bodyTop = Math.min(startY, endY);
				final float bodyBottom = Math.max(startY, endY);
				drawList.addRectFilled(x1, bodyTop, x2, bodyBottom, noteColor(column, 0.45f));
				final int cap = noteColor(column, 1f);
				drawList.addRectFilled(x1, startY - thickness * 0.5f, x2, startY + thickness * 0.5f, cap, 2f);
				drawList.addRectFilled(x1, endY - thickness * 0.5f, x2, endY + thickness * 0.5f, cap, 2f);
			} else if (note.type == ChartViewData.NOTE_MINE) {
				final float centerX = (x1 + x2) * 0.5f;
				final float radius = Math.min(thickness, (x2 - x1) * 0.5f);
				drawList.addCircleFilled(centerX, startY, radius, ImGui.getColorU32(0.75f, 0.45f, 1f, 0.95f));
				drawList.addLine(centerX - radius, startY - radius, centerX + radius, startY + radius,
						ImGui.getColorU32(0f, 0f, 0f, 0.8f), 1.2f);
				drawList.addLine(centerX - radius, startY + radius, centerX + radius, startY - radius,
						ImGui.getColorU32(0f, 0f, 0f, 0.8f), 1.2f);
			} else {
				drawList.addRectFilled(x1, startY - thickness * 0.5f, x2, startY + thickness * 0.5f,
						noteColor(column, 1f), 2f);
			}
		}
	}

	private static int noteColor(int column, float alpha) {
		final int lane = data.displayLanes[column];
		if (data.mode.isScratchKey(lane)) {
			return ImGui.getColorU32(1f, 0.35f, 0.42f, alpha);
		}
		final int perSide = Math.max(1, data.mode.key / Math.max(1, data.mode.player));
		if ((lane % perSide) % 2 == 0) {
			return ImGui.getColorU32(0.96f, 0.96f, 0.98f, alpha);
		}
		return ImGui.getColorU32(0.35f, 0.70f, 1f, alpha);
	}
}
