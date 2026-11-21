package bms.player.beatoraja.modmenu;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import bms.model.BMSModel;
import bms.model.LongNote;
import bms.model.MineNote;
import bms.model.Mode;
import bms.model.Note;
import bms.model.TimeLine;

/**
 * 谱面窗口的只读快照：打开窗口时把谱面模型扫一遍，之后每帧只做几何换算。
 *
 * <p>内部同时保留两套坐标：拍与微秒。拍坐标里 {@link TimeLine#getSection()} 的 1.0 等于 4 拍，
 * 所以拍数 = section × 4；小节长度变化由 section 的增量体现，不需要额外的小节表。</p>
 *
 * @author endlessdream
 */
public final class ChartViewData {

	/** 皿的轨道宽度权重：白键 1.0、蓝键 0.8，皿比白键宽 */
	public static final float SCRATCH_WEIGHT = 1.4f;

	/** 普通单点音符 */
	public static final int NOTE_NORMAL = 0;
	/** 长条，endBeat / endMicro 有效 */
	public static final int NOTE_LONG = 1;
	/** 地雷 */
	public static final int NOTE_MINE = 2;

	/** 一个音符在谱面上的位置，只保留绘制需要的最小信息 */
	public static final class NoteItem {
		public final float startBeat;
		public final float endBeat;
		public final long startMicro;
		public final long endMicro;
		public final int column;
		public final int type;

		private NoteItem(float startBeat, float endBeat, long startMicro, long endMicro, int column, int type) {
			this.startBeat = startBeat;
			this.endBeat = endBeat;
			this.startMicro = startMicro;
			this.endMicro = endMicro;
			this.column = column;
			this.type = type;
		}
	}

	/** BPM 变化或 STOP 标记，画在左侧标尺栏 */
	public static final class Marker {
		public final float beat;
		public final long micro;
		public final String text;
		public final boolean stop;

		private Marker(float beat, long micro, String text, boolean stop) {
			this.beat = beat;
			this.micro = micro;
			this.text = text;
			this.stop = stop;
		}
	}

	/** 小节线，beat / micro 是小节起点，number 从 1 开始 */
	public static final class MeasureMark {
		public final float beat;
		public final long micro;
		public final int number;

		private MeasureMark(float beat, long micro, int number) {
			this.beat = beat;
			this.micro = micro;
			this.number = number;
		}
	}

	public final Mode mode;
	/** 显示列 → BMS lane 索引 */
	public final int[] displayLanes;
	/** 显示列 → 轨道宽度权重：皿 1.4，白键 1.0，蓝键 0.8 */
	public final float[] laneWeights;
	/** 每名玩家一侧的起始显示列，双人谱用于在两侧之间留空隙 */
	public final int[] blockStarts;
	public final NoteItem[] notes;
	public final Marker[] markers;
	public final MeasureMark[] measures;
	/** 显示列 → 是否出现过音符，供「隐藏空轨」使用 */
	public final boolean[] laneUsed;
	public final float maxBeat;
	public final long maxMicro;
	public final double minBpm;
	public final double maxBpm;
	public final int totalNotes;
	public final String title;

	private ChartViewData(Mode mode, int[] displayLanes, float[] laneWeights, int[] blockStarts, NoteItem[] notes,
			Marker[] markers, MeasureMark[] measures, boolean[] laneUsed, float maxBeat, long maxMicro, double minBpm,
			double maxBpm, int totalNotes, String title) {
		this.mode = mode;
		this.displayLanes = displayLanes;
		this.laneWeights = laneWeights;
		this.blockStarts = blockStarts;
		this.notes = notes;
		this.markers = markers;
		this.measures = measures;
		this.laneUsed = laneUsed;
		this.maxBeat = maxBeat;
		this.maxMicro = maxMicro;
		this.minBpm = minBpm;
		this.maxBpm = maxBpm;
		this.totalNotes = totalNotes;
		this.title = title;
	}

	public static ChartViewData build(BMSModel model) {
		if (model == null || model.getMode() == null) {
			return null;
		}
		final Mode mode = model.getMode();
		final int laneCount = mode.key;
		final int[] display = buildDisplayLanes(mode);
		final float[] weights = buildLaneWeights(mode, display);
		final int[] columnOfLane = new int[laneCount];
		Arrays.fill(columnOfLane, -1);
		for (int c = 0; c < display.length; c++) {
			columnOfLane[display[c]] = c;
		}

		final List<NoteItem> notes = new ArrayList<>();
		final List<Marker> markers = new ArrayList<>();
		final List<MeasureMark> measures = new ArrayList<>();
		final boolean[] laneUsed = new boolean[display.length];

		double previousBpm = model.getBpm() > 0 ? model.getBpm() : 0;
		int measureNumber = 0;
		float maxBeat = 0;
		long maxMicro = 0;

		for (TimeLine timeline : model.getAllTimeLines()) {
			final float beat = (float) (timeline.getSection() * 4.0);
			final long micro = timeline.getMicroTime();
			if (timeline.getSectionLine()) {
				measureNumber++;
				measures.add(new MeasureMark(beat, micro, measureNumber));
			}
			if (beat > maxBeat) {
				maxBeat = beat;
			}
			if (micro > maxMicro) {
				maxMicro = micro;
			}

			final double bpm = timeline.getBPM();
			if (bpm > 0) {
				if (previousBpm > 0 && Math.abs(bpm - previousBpm) > 1e-6) {
					markers.add(new Marker(beat, micro, formatBpm(bpm), false));
				}
				previousBpm = bpm;
			}
			if (timeline.getMicroStop() > 0) {
				markers.add(new Marker(beat, micro, "STOP", true));
			}

			final int lanes = Math.min(laneCount, timeline.getLaneCount());
			for (int lane = 0; lane < lanes; lane++) {
				final Note note = timeline.getNote(lane);
				if (note == null) {
					continue;
				}
				final int column = columnOfLane[lane];
				if (column < 0) {
					continue;
				}
				if (note instanceof LongNote) {
					final LongNote ln = (LongNote) note;
					// 只从长条的头部开始画，尾部由 pair 提供
					if (ln.isEnd()) {
						continue;
					}
					final LongNote pair = ln.getPair();
					float endBeat = pair != null ? (float) (pair.getSection() * 4.0) : beat;
					long endMicro = pair != null ? pair.getMicroTime() : micro;
					if (endBeat < beat) {
						endBeat = beat;
					}
					if (endMicro < micro) {
						endMicro = micro;
					}
					notes.add(new NoteItem(beat, endBeat, micro, endMicro, column, NOTE_LONG));
					laneUsed[column] = true;
				} else if (note instanceof MineNote) {
					notes.add(new NoteItem(beat, beat, micro, micro, column, NOTE_MINE));
					laneUsed[column] = true;
				} else {
					notes.add(new NoteItem(beat, beat, micro, micro, column, NOTE_NORMAL));
					laneUsed[column] = true;
				}
			}
		}

		final int blocks = Math.max(1, mode.player);
		final int[] blockStarts = new int[blocks];
		for (int b = 0; b < blocks; b++) {
			blockStarts[b] = b * display.length / blocks;
		}

		final double minBpm = model.getMinBPM() > 0 ? model.getMinBPM() : model.getBpm();
		final double maxBpm = model.getMaxBPM() > 0 ? model.getMaxBPM() : model.getBpm();

		return new ChartViewData(mode, display, weights, blockStarts, notes.toArray(new NoteItem[0]),
				markers.toArray(new Marker[0]), measures.toArray(new MeasureMark[0]), laneUsed, maxBeat, maxMicro,
				minBpm, maxBpm, model.getTotalNotes(), model.getTitle() == null ? "" : model.getTitle());
	}

	/**
	 * 显示列顺序：两侧的皿都放在各自的最外侧。
	 *
	 * <p>单人谱皿在最左；双人谱第一侧皿在最左、第二侧皿在最右，与 beatoraja 默认皮肤一致。</p>
	 */
	public static int[] buildDisplayLanes(Mode mode) {
		final int player = Math.max(1, mode.player);
		final int perSide = Math.max(1, mode.key / player);
		final int[] order = new int[mode.key];
		int index = 0;
		for (int side = 0; side < player; side++) {
			final int base = side * perSide;
			final int end = Math.min(base + perSide, mode.key);
			// 第一侧皿在前（靠左），其余侧皿在后（靠右）
			if (side == 0) {
				for (int lane = base; lane < end; lane++) {
					if (mode.isScratchKey(lane)) {
						order[index++] = lane;
					}
				}
			}
			for (int lane = base; lane < end; lane++) {
				if (!mode.isScratchKey(lane)) {
					order[index++] = lane;
				}
			}
			if (side != 0) {
				for (int lane = base; lane < end; lane++) {
					if (mode.isScratchKey(lane)) {
						order[index++] = lane;
					}
				}
			}
		}
		return index == order.length ? order : Arrays.copyOf(order, index);
	}

	private static float[] buildLaneWeights(Mode mode, int[] display) {
		final int perSide = Math.max(1, mode.key / Math.max(1, mode.player));
		final float[] weights = new float[display.length];
		for (int c = 0; c < display.length; c++) {
			final int lane = display[c];
			if (mode.isScratchKey(lane)) {
				weights[c] = SCRATCH_WEIGHT;
			} else {
				weights[c] = (lane % perSide) % 2 == 0 ? 1.0f : 0.8f;
			}
		}
		return weights;
	}

	private static String formatBpm(double bpm) {
		if (Math.abs(bpm - Math.rint(bpm)) < 1e-6) {
			return String.valueOf((long) Math.rint(bpm));
		}
		return String.format(Locale.ROOT, "%.2f", bpm);
	}
}
