package bms.player.beatoraja.audio;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * STFT-SFV1 Chiptune Timbre Converter（引擎内实现）。
 *
 * <p>对加载进内存的 PCM 依次执行：STFT 谐波重合成 → SFC_1 → 保守瞬态/抖动
 * （仅 &lt;1s）→ SnesPass 风格。长音频（&gt;5s）没有 Demucs 分轨，整段按逐帧 f0
 * 处理后再进 SnesPass 风格。</p>
 */
public class TimbreConverter {

    private static final Logger logger = LoggerFactory.getLogger(TimbreConverter.class);

    private static volatile boolean enabled;

    /** 仅用于单元测试：STFT → ISTFT 往返。 */
    static float[] debugRoundTrip(float[] source) {
        final int len = source.length;
        final int frames = frameCount(len);
        final float[] win = hannPeriodic();
        final float[] wsum = windowSum(len, win);
        final float[] acc = new float[len + N_FFT];
        final float[] re = new float[N_FFT];
        final float[] im = new float[N_FFT];
        final Fft fft = fft(N_FFT);
        for (int k = 0; k < frames; k++) {
            windowedFrame(source, k * HOP - PAD, win, re, im);
            fft.transform(re, im, false);
            fft.transform(re, im, true);
            for (int j = 0; j < N_FFT; j++) {
                acc[k * HOP + j] += re[j] * win[j];
            }
        }
        float[] out = new float[len];
        for (int i = 0; i < len; i++) {
            out[i] = wsum[i + PAD] > 1e-8f ? acc[i + PAD] / wsum[i + PAD] : 0f;
        }
        return out;
    }

    private static final int N_FFT = 2048;
    private static final int HOP = 256;
    private static final int BINS = N_FFT / 2 + 1;
    private static final int PAD = N_FFT / 2;

    private static final float LOWPASS_HZ = 12000f;
    private static final float DUTY = 0.25f;
    private static final float PEAK_LIMIT = 0.95f;
    private static final double LONG_SECONDS = 5.0;
    private static final int LIFTER = 35;

    private static final int SNES_RATE = 32000;
    private static final double ECHO_MS = 24.0;
    private static final double ECHO_FEEDBACK = 0.22;
    private static final double ECHO_VOLUME = 0.22;
    private static final double MAIN_VOLUME = 0.85;

    private static final int[] HARMONIC_DELTA = {-2, -1, 0, 1, 2};
    private static final float[] HARMONIC_DELTA_WEIGHT = {0.25f, 0.5f, 1.0f, 0.5f, 0.25f};

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        boolean previous = enabled;
        enabled = value;
        if (previous != value) {
            EFFECT_GENERATION.incrementAndGet();
        }
    }

    /** 开关代次：开关变化后旧的 AudioCache 键不再命中。 */
    private static final java.util.concurrent.atomic.AtomicInteger EFFECT_GENERATION =
            new java.util.concurrent.atomic.AtomicInteger();

    static int getEffectGeneration() {
        return EFFECT_GENERATION.get();
    }

    /**
     * 谱面键音加载深度。只有 AudioCache 加载的谱面键音会被转换，
     * 菜单/系统音效（soundmap）不经过这里。
     */
    private static final ThreadLocal<Integer> CHART_LOAD_DEPTH = ThreadLocal.withInitial(() -> 0);

    static void beginChartLoad() {
        CHART_LOAD_DEPTH.set(CHART_LOAD_DEPTH.get() + 1);
    }

    static void endChartLoad() {
        int depth = CHART_LOAD_DEPTH.get();
        CHART_LOAD_DEPTH.set(depth > 1 ? depth - 1 : 0);
    }

    static boolean isChartConversionActive() {
        return enabled && CHART_LOAD_DEPTH.get() > 0;
    }

    /**
     * 对单个 PCM 执行完整的 STFT-SFV1 转换；失败时原样返回，不影响播放。
     *
     * @param pcm  已解码并按驱动格式转换过的 PCM
     * @param name 键音文件名，仅用于瞬态/抖动的固定随机种子
     */
    public static PCM convert(PCM pcm, String name) {
        if (!isChartConversionActive() || pcm == null) {
            return pcm;
        }
        try {
            final int channels = pcm.channels;
            final int rate = pcm.sampleRate;
            final int frames = pcm.len / channels;
            if (channels <= 0 || rate <= 0 || frames <= 0) {
                return pcm;
            }
            float[][] data = extract(pcm, channels, frames);
            final double seconds = (double) frames / rate;

            harmonicResynth(data, rate, seconds > LONG_SECONDS);
            sfc1(data, rate);
            if (seconds < 1.0) {
                data = transientJitter(data, rate, seed(name));
            }
            snesPass(data, rate);

            return build(pcm, channels, rate, data);
        } catch (Throwable t) {
            logger.warn("TimbreConverter: 转换失败，保留原音源 {} : {}", name, t.toString());
            return pcm;
        }
    }

    /**
     * 没有文件名可用时（切片、LDJ 直读）按 PCM 内容派生稳定种子。
     */
    public static PCM convert(PCM pcm) {
        if (!isChartConversionActive() || pcm == null) {
            return pcm;
        }
        return convert(pcm, contentName(pcm));
    }

    private static String contentName(PCM pcm) {
        if (pcm == null) {
            return null;
        }
        int step = Math.max(1, pcm.len / 3);
        long hash = pcm.len * 31L + pcm.channels;
        hash = hash * 31 + pcm.sampleRate;
        hash = hash * 31 + readSample(pcm, pcm.start);
        hash = hash * 31 + readSample(pcm, pcm.start + step);
        hash = hash * 31 + readSample(pcm, pcm.start + step * 2);
        return "pcm-" + hash;
    }

    private static long readSample(PCM pcm, int index) {
        if (index < pcm.start || index >= pcm.start + pcm.len) {
            return 0L;
        }
        if (pcm instanceof ShortPCM) {
            return ((short[]) pcm.sample)[index];
        }
        if (pcm instanceof ShortDirectPCM) {
            return ((ByteBuffer) pcm.sample).order(ByteOrder.LITTLE_ENDIAN).getShort(index * 2);
        }
        if (pcm instanceof FloatPCM) {
            return Float.floatToIntBits(((float[]) pcm.sample)[index]);
        }
        return 0L;
    }

    private static float[][] extract(PCM pcm, int channels, int frames) {
        final float[][] data = new float[channels][frames];
        final int start = pcm.start;
        if (pcm instanceof ShortPCM) {
            short[] sample = (short[]) pcm.sample;
            for (int f = 0; f < frames; f++) {
                for (int c = 0; c < channels; c++) {
                    data[c][f] = sample[start + f * channels + c] / 32768f;
                }
            }
        } else if (pcm instanceof ShortDirectPCM) {
            ByteBuffer sample = ((ByteBuffer) pcm.sample).order(ByteOrder.LITTLE_ENDIAN);
            for (int f = 0; f < frames; f++) {
                for (int c = 0; c < channels; c++) {
                    data[c][f] = sample.getShort((start + f * channels + c) * 2) / 32768f;
                }
            }
        } else if (pcm instanceof FloatPCM) {
            float[] sample = (float[]) pcm.sample;
            for (int f = 0; f < frames; f++) {
                for (int c = 0; c < channels; c++) {
                    data[c][f] = sample[start + f * channels + c];
                }
            }
        } else {
            throw new IllegalArgumentException("unsupported PCM type: " + pcm.getClass().getName());
        }
        return data;
    }

    private static PCM build(PCM original, int channels, int rate, float[][] data) {
        final int len = data[0].length * channels;
        if (original instanceof ShortPCM) {
            short[] sample = new short[len];
            for (int f = 0; f < data[0].length; f++) {
                for (int c = 0; c < channels; c++) {
                    sample[f * channels + c] = toShort(data[c][f]);
                }
            }
            return new ShortPCM(channels, rate, 0, len, sample);
        }
        if (original instanceof ShortDirectPCM) {
            ByteBuffer sample = PCM.getDirectByteBuffer(len * 2).order(ByteOrder.LITTLE_ENDIAN);
            for (int f = 0; f < data[0].length; f++) {
                for (int c = 0; c < channels; c++) {
                    sample.putShort((f * channels + c) * 2, toShort(data[c][f]));
                }
            }
            return new ShortDirectPCM(channels, rate, 0, len, sample);
        }
        if (original instanceof FloatPCM) {
            float[] sample = new float[len];
            for (int f = 0; f < data[0].length; f++) {
                for (int c = 0; c < channels; c++) {
                    sample[f * channels + c] = (float) clip(data[c][f]);
                }
            }
            return new FloatPCM(channels, rate, 0, len, sample);
        }
        return original;
    }

    private static short toShort(float value) {
        return (short) Math.round(clip(value) * 32767.0);
    }

    private static double clip(double value) {
        return value < -1.0 ? -1.0 : value > 1.0 ? 1.0 : value;
    }

    // ------------------------------------------------------------------
    // 第一级 + 第二级：STFT 谐波重合成 → SFC_1
    // ------------------------------------------------------------------

    private static void harmonicResynth(float[][] data, int rate, boolean perFrameF0) {
        final int len = data[0].length;
        final int frames = frameCount(len);
        final double sourceRms = rms(data);
        final float staticF0 = perFrameF0 ? 0f : detectPitch(mono(data), rate);
        if (staticF0 <= 0f && !perFrameF0) {
            return;
        }

        final Fft fft = fft(N_FFT);
        final float[] window = hannPeriodic();
        final float[] windowSum = windowSum(len, window);
        final float[] re = new float[N_FFT];
        final float[] im = new float[N_FFT];
        final float[] outRe = new float[N_FFT];
        final float[] outIm = new float[N_FFT];
        final float[] mag = new float[BINS];
        final float[] newMag = new float[BINS];
        final int[] candidates = new int[BINS];
        final int[] harmonicBins = new int[BINS];
        final int[] harmonicOrders = new int[BINS];
        final float[] harmonicSource = new float[BINS];
        final float[] harmonicTarget = new float[BINS];

        for (int c = 0; c < data.length; c++) {
            final float[] source = data[c];
            final float[] acc = new float[len + N_FFT];
            for (int k = 0; k < frames; k++) {
                final int start = k * HOP - PAD;
                windowedFrame(source, start, window, re, im);
                fft.transform(re, im, false);

                float peak = 0f;
                for (int b = 0; b < BINS; b++) {
                    float m = (float) Math.sqrt(re[b] * re[b] + im[b] * im[b]);
                    mag[b] = m;
                    if (m > peak) {
                        peak = m;
                    }
                }

                System.arraycopy(re, 0, outRe, 0, N_FFT);
                System.arraycopy(im, 0, outIm, 0, N_FFT);

                if (peak >= 1e-7f) {
                    final float f0 = perFrameF0 ? framePitch(mag, peak, rate) : staticF0;
                    if (f0 > 0f) {
                        int candidateCount = 0;
                        for (int i = 1; i < BINS - 1; i++) {
                            if (mag[i] >= mag[i - 1] && mag[i] >= mag[i + 1] && mag[i] > 0.04f * peak) {
                                candidates[candidateCount++] = i;
                            }
                        }
                        if (candidateCount > 0) {
                            System.arraycopy(mag, 0, newMag, 0, BINS);
                            modifyHarmonics(newMag, mag, candidates, candidateCount, f0, rate,
                                    harmonicBins, harmonicOrders, harmonicSource, harmonicTarget);
                            for (int b = 0; b < BINS; b++) {
                                if (mag[b] > 1e-12f) {
                                    float scale = newMag[b] / mag[b];
                                    outRe[b] = re[b] * scale;
                                    outIm[b] = im[b] * scale;
                                } else {
                                    outRe[b] = 0f;
                                    outIm[b] = 0f;
                                }
                            }
                        }
                    }
                }

                fft.transform(outRe, outIm, true);
                for (int j = 0; j < N_FFT; j++) {
                    acc[k * HOP + j] += outRe[j] * window[j];
                }
            }
            for (int i = 0; i < len; i++) {
                float w = windowSum[i + PAD];
                data[c][i] = w > 1e-8f ? acc[i + PAD] / w : 0f;
            }
            lowpass(data[c], LOWPASS_HZ, rate);
        }
        matchLoudness(data, sourceRms);
    }

    /**
     * 把谐波峰振幅替换成 25% 脉冲的谐波比例，保留总谐波能量。
     * candidates 是当前帧的谱峰下标；frameF0 为 0 时不处理。
     */
    private static void modifyHarmonics(float[] newMag, float[] mag, int[] candidates, int candidateCount,
                                        float frameF0, int rate, int[] harmonicBins, int[] harmonicOrders,
                                        float[] harmonicSource, float[] harmonicTarget) {
        int count = 0;
        for (int ci = 0; ci < candidateCount; ci++) {
            int bin = candidates[ci];
            float f = bin * (float) rate / N_FFT;
            int n = Math.round(f / frameF0);
            if (n >= 1 && n <= 64 && Math.abs(f - n * frameF0) <= 0.02f * frameF0) {
                harmonicBins[count] = bin;
                harmonicOrders[count] = n;
                count++;
            }
        }
        if (count == 0) {
            return;
        }

        double weightNorm = 0.0;
        double originNorm = 0.0;
        for (int i = 0; i < count; i++) {
            double weight = Math.abs(Math.sin(Math.PI * harmonicOrders[i] * DUTY)) / harmonicOrders[i];
            double origin = mag[harmonicBins[i]];
            harmonicSource[i] = (float) origin;
            harmonicTarget[i] = (float) weight;
            weightNorm += weight * weight;
            originNorm += origin * origin;
        }
        weightNorm = Math.sqrt(weightNorm) + 1e-9;
        originNorm = Math.sqrt(originNorm);

        final int[] delta = HARMONIC_DELTA;
        final float[] deltaWeight = HARMONIC_DELTA_WEIGHT;
        for (int i = 0; i < count; i++) {
            double target = harmonicTarget[i] / weightNorm * originNorm;
            double gain = target / (harmonicSource[i] + 1e-9);
            float deltaGain = (float) (gain - 1.0);
            for (int d = 0; d < delta.length; d++) {
                int j = harmonicBins[i] + delta[d];
                if (j >= 0 && j < BINS) {
                    newMag[j] *= 1.0f + deltaGain * deltaWeight[d];
                }
            }
        }
    }

    private static void sfc1(float[][] data, int rate) {
        final int len = data[0].length;
        final int frames = frameCount(len);
        final double sourceRms = rms(data);
        final Fft fft = fft(N_FFT);
        final float[] window = hannPeriodic();
        final float[] windowSum = windowSum(len, window);
        final float[] carrierRe = new float[N_FFT];
        final float[] carrierIm = new float[N_FFT];
        final float[] sourceRe = new float[N_FFT];
        final float[] sourceIm = new float[N_FFT];
        final float[] outRe = new float[N_FFT];
        final float[] outIm = new float[N_FFT];
        final float[] cepstrumRe = new float[N_FFT];
        final float[] cepstrumIm = new float[N_FFT];
        final float[] carrierMag = new float[BINS];
        final float[] sourceMag = new float[BINS];
        final float[] envelope = new float[BINS];
        final int fade = Math.min(len / 2, (int) (0.003 * rate));

        for (int c = 0; c < data.length; c++) {
            final float[] source = data[c];
            final float[] carrier = squareCarrier(source);
            lowpass(carrier, LOWPASS_HZ, rate);
            final float[] acc = new float[len + N_FFT];

            for (int k = 0; k < frames; k++) {
                final int start = k * HOP - PAD;
                windowedFrame(carrier, start, window, carrierRe, carrierIm);
                fft.transform(carrierRe, carrierIm, false);
                float carrierPeak = 0f;
                for (int b = 0; b < BINS; b++) {
                    float m = (float) Math.sqrt(carrierRe[b] * carrierRe[b] + carrierIm[b] * carrierIm[b]);
                    carrierMag[b] = m;
                    if (m > carrierPeak) {
                        carrierPeak = m;
                    }
                }

                windowedFrame(source, start, window, sourceRe, sourceIm);
                fft.transform(sourceRe, sourceIm, false);
                for (int b = 0; b < BINS; b++) {
                    sourceMag[b] = (float) Math.sqrt(sourceRe[b] * sourceRe[b] + sourceIm[b] * sourceIm[b]);
                }

                cepstralEnvelope(sourceMag, cepstrumRe, cepstrumIm, envelope, fft);

                for (int b = 0; b < BINS; b++) {
                    float mask = Math.min(1f, carrierMag[b] / (carrierPeak + 1e-9f));
                    float amplitude = envelope[b] * mask;
                    if (carrierMag[b] > 1e-12f) {
                        outRe[b] = amplitude * carrierRe[b] / carrierMag[b];
                        outIm[b] = amplitude * carrierIm[b] / carrierMag[b];
                    } else {
                        outRe[b] = 0f;
                        outIm[b] = 0f;
                    }
                }

                inverseReal(fft, outRe, outIm, sourceRe, sourceIm);
                for (int j = 0; j < N_FFT; j++) {
                    acc[k * HOP + j] += sourceRe[j] * window[j];
                }
            }

            for (int i = 0; i < len; i++) {
                float w = windowSum[i + PAD];
                data[c][i] = w > 1e-8f ? acc[i + PAD] / w : 0f;
            }
            lowpass(data[c], LOWPASS_HZ, rate);
            for (int i = 0; i < len; i++) {
                data[c][i] = Math.round(clip(data[c][i]) * 32768.0f) / 32768f;
            }
            if (fade > 0) {
                for (int i = 0; i < fade; i++) {
                    float ramp = fade > 1 ? (float) i / (fade - 1) : 0f;
                    data[c][i] *= ramp;
                    data[c][len - 1 - i] *= ramp;
                }
            }
        }
        matchLoudness(data, sourceRms);
    }

    private static void cepstralEnvelope(float[] sourceMag, float[] cepstrumRe, float[] cepstrumIm,
                                         float[] envelope, Fft fft) {
        Arrays.fill(cepstrumRe, 0f);
        Arrays.fill(cepstrumIm, 0f);
        cepstrumRe[0] = (float) Math.log(sourceMag[0] + 1e-7);
        for (int b = 1; b < N_FFT / 2; b++) {
            float value = (float) Math.log(sourceMag[b] + 1e-7);
            cepstrumRe[b] = value;
            cepstrumRe[N_FFT - b] = value;
        }
        cepstrumRe[N_FFT / 2] = (float) Math.log(sourceMag[N_FFT / 2] + 1e-7);
        fft.transform(cepstrumRe, cepstrumIm, true);

        for (int b = LIFTER; b < N_FFT - LIFTER; b++) {
            cepstrumRe[b] = 0f;
        }
        Arrays.fill(cepstrumIm, 0f);
        fft.transform(cepstrumRe, cepstrumIm, false);
        for (int b = 0; b < BINS; b++) {
            envelope[b] = (float) Math.exp(cepstrumRe[b]);
        }
    }

    private static float[] squareCarrier(float[] source) {
        float mean = 0f;
        for (float v : source) {
            mean += v;
        }
        mean /= source.length;
        float scale = 0f;
        for (float v : source) {
            scale = Math.max(scale, Math.abs(v - mean));
        }
        scale += 1e-9f;
        float[] carrier = new float[source.length];
        for (int i = 0; i < source.length; i++) {
            carrier[i] = Math.signum((source[i] - mean) / scale);
        }
        return carrier;
    }

    // ------------------------------------------------------------------
    // 第三级：保守瞬态/抖动（<1s）
    // ------------------------------------------------------------------

    private static float[][] transientJitter(float[][] data, int rate, long seed) {
        final int len = data[0].length;
        final Random rng = new Random(seed);
        final int attack = (int) ((0.0005 + rng.nextFloat() * 0.0015) * rate);
        final int release = (int) ((0.0005 + rng.nextFloat() * 0.0015) * rate);
        final int jitter = (int) (rng.nextFloat() * 0.0020 * rate);
        final double tau = (0.25 + rng.nextFloat() * 0.35) * rate;

        final float[] env = new float[len];
        for (int i = 0; i < len; i++) {
            env[i] = (float) Math.exp(-i / tau);
        }
        if (attack > 1) {
            for (int i = 0; i < attack; i++) {
                env[i] *= (float) i / attack;
            }
        }
        if (release > 1) {
            for (int i = 0; i < release; i++) {
                env[len - release + i] *= (float) (release - 1 - i) / (release - 1);
            }
        }

        final float[][] out = new float[data.length][len + jitter];
        for (int c = 0; c < data.length; c++) {
            for (int i = 0; i < len; i++) {
                out[c][jitter + i] = data[c][i] * env[i];
            }
        }
        matchLoudness(out, rms(data));
        return out;
    }

    private static long seed(String name) {
        if (name == null) {
            return 0L;
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(name.getBytes(StandardCharsets.UTF_8));
            long value = 0L;
            for (int i = 0; i < 4; i++) {
                value = (value << 8) | (digest[i] & 0xffL);
            }
            return value;
        } catch (Exception e) {
            return name.hashCode();
        }
    }

    // ------------------------------------------------------------------
    // 第四级：SnesPass 风格（32k / 4-bit BRR / 24ms echo）
    // ------------------------------------------------------------------

    private static void snesPass(float[][] data, int rate) {
        final int len = data[0].length;
        final double sourceRms = rms(data);
        final int delay = Math.max(1, (int) (ECHO_MS / 1000.0 * SNES_RATE));

        for (int c = 0; c < data.length; c++) {
            float[] down = resample(data[c], rate, SNES_RATE);
            brrQuantize(down);

            float[] echo = down.clone();
            for (int k = 1; k <= 3; k++) {
                int shift = k * delay;
                double feedback = Math.pow(ECHO_FEEDBACK, k);
                for (int i = shift; i < echo.length; i++) {
                    echo[i] += (float) (feedback * down[i - shift]);
                }
            }
            lowpass(echo, 9000f, SNES_RATE);
            for (int i = 0; i < down.length; i++) {
                down[i] = (float) (MAIN_VOLUME * down[i] + ECHO_VOLUME * echo[i]);
            }

            float[] up = resample(down, SNES_RATE, rate);
            System.arraycopy(up, 0, data[c], 0, Math.min(up.length, len));
            for (int i = Math.min(up.length, len); i < len; i++) {
                data[c][i] = 0f;
            }
        }
        matchLoudness(data, sourceRms);
    }

    private static void brrQuantize(float[] data) {
        final int block = 16;
        final int[] flat = new int[block];
        for (int start = 0; start < data.length; start += block) {
            int end = Math.min(start + block, data.length);
            int peak = 0;
            for (int i = start; i < end; i++) {
                flat[i - start] = (int) Math.round(clip(data[i]) * 32767.0);
                peak = Math.max(peak, Math.abs(flat[i - start]));
            }
            double shift = Math.max(0.0, Math.ceil(Math.log(Math.max(peak + 1e-9, 1e-9) / 7.0) / Math.log(2.0)));
            double scale = Math.pow(2.0, shift);
            for (int i = start; i < end; i++) {
                long q = Math.round(flat[i - start] / scale);
                q = Math.max(-8, Math.min(7, q));
                data[i] = (float) (q * scale / 32768.0);
            }
        }
    }

    private static float[] resample(float[] source, int inRate, int outRate) {
        if (inRate == outRate) {
            return source.clone();
        }
        long key = ((long) inRate << 32) | (outRate & 0xffffffffL);
        return RESAMPLERS.computeIfAbsent(key, k -> new Polyphase(inRate, outRate)).apply(source);
    }

    private static final Map<Long, Polyphase> RESAMPLERS = new ConcurrentHashMap<>();

    /** scipy.signal.resample_poly(..., window=('kaiser', 5.0)) 的等价实现。 */
    private static final class Polyphase {
        private final int up;
        private final int down;
        private final int nPreRemove;
        private final float[][] coefficients;

        Polyphase(int inRate, int outRate) {
            int gcd = gcd(inRate, outRate);
            this.up = outRate / gcd;
            this.down = inRate / gcd;
            int maxRate = Math.max(up, down);
            int halfLen = 10 * maxRate;
            float[] filter = firwinLowpass(2 * halfLen + 1, 1.0 / maxRate, 5.0);
            int nPrePad = down - (halfLen % down);
            this.nPreRemove = (halfLen + nPrePad) / down;
            int paddedLength = nPrePad + filter.length;
            this.coefficients = new float[up][];
            for (int phase = 0; phase < up; phase++) {
                int count = paddedLength > phase ? (paddedLength - 1 - phase) / up + 1 : 0;
                float[] coeff = new float[count];
                for (int q = 0; q < count; q++) {
                    int index = phase + q * up;
                    if (index >= nPrePad) {
                        coeff[q] = filter[index - nPrePad] * up;
                    }
                }
                coefficients[phase] = coeff;
            }
        }

        float[] apply(float[] source) {
            final int nIn = source.length;
            final int nOut = (int) (((long) nIn * up + down - 1) / down);
            final float[] out = new float[nOut];
            for (int m = 0; m < nOut; m++) {
                long base = (long) (nPreRemove + m) * down;
                int phase = (int) (base % up);
                long baseIndex = base / up;
                float[] coeff = coefficients[phase];
                double sum = 0.0;
                for (int q = 0; q < coeff.length; q++) {
                    long index = baseIndex - q;
                    if (index >= 0 && index < nIn) {
                        sum += source[(int) index] * coeff[q];
                    }
                }
                out[m] = (float) sum;
            }
            return out;
        }
    }

    private static int gcd(int a, int b) {
        return b == 0 ? a : gcd(b, a % b);
    }

    /** scipy.signal.firwin 低通 + 对称 Kaiser 窗。 */
    private static float[] firwinLowpass(int numTaps, double cutoff, double beta) {
        double[] filter = new double[numTaps];
        double mid = (numTaps - 1) / 2.0;
        double sum = 0.0;
        for (int i = 0; i < numTaps; i++) {
            double m = i - mid;
            double sinc = m == 0.0 ? 1.0 : Math.sin(Math.PI * cutoff * m) / (Math.PI * cutoff * m);
            double value = cutoff * sinc * kaiserWindow(i, numTaps, beta);
            filter[i] = value;
            sum += value;
        }
        float[] out = new float[numTaps];
        for (int i = 0; i < numTaps; i++) {
            out[i] = (float) (filter[i] / sum);
        }
        return out;
    }

    private static double kaiserWindow(int index, int length, double beta) {
        double alpha = (length - 1) / 2.0;
        double ratio = (index - alpha) / alpha;
        double value = 1.0 - ratio * ratio;
        return besselI0(beta * Math.sqrt(Math.max(0.0, value))) / besselI0(beta);
    }

    private static double besselI0(double x) {
        double sum = 1.0;
        double term = 1.0;
        double half = x / 2.0;
        for (int k = 1; k < 64; k++) {
            term *= (half / k) * (half / k);
            sum += term;
            if (term < 1e-15 * sum) {
                break;
            }
        }
        return sum;
    }

    // ------------------------------------------------------------------
    // 通用工具
    // ------------------------------------------------------------------

    private static int frameCount(int len) {
        return 1 + len / HOP;
    }

    private static final float[] HANN = createHann();

    private static float[] hannPeriodic() {
        return HANN;
    }

    private static float[] createHann() {
        float[] window = new float[N_FFT];
        for (int i = 0; i < N_FFT; i++) {
            window[i] = (float) (0.5 - 0.5 * Math.cos(2.0 * Math.PI * i / N_FFT));
        }
        return window;
    }

    private static float[] windowSum(int len, float[] window) {
        float[] sum = new float[len + N_FFT];
        int frames = frameCount(len);
        for (int k = 0; k < frames; k++) {
            for (int j = 0; j < N_FFT; j++) {
                sum[k * HOP + j] += window[j] * window[j];
            }
        }
        return sum;
    }

    private static void windowedFrame(float[] source, int start, float[] window, float[] re, float[] im) {
        for (int j = 0; j < N_FFT; j++) {
            int index = start + j;
            re[j] = index >= 0 && index < source.length ? source[index] * window[j] : 0f;
            im[j] = 0f;
        }
    }

    private static void inverseReal(Fft fft, float[] halfRe, float[] halfIm, float[] fullRe, float[] fullIm) {
        fullRe[0] = halfRe[0];
        fullIm[0] = 0f;
        fullRe[N_FFT / 2] = halfRe[N_FFT / 2];
        fullIm[N_FFT / 2] = 0f;
        for (int b = 1; b < N_FFT / 2; b++) {
            fullRe[b] = halfRe[b];
            fullIm[b] = halfIm[b];
            fullRe[N_FFT - b] = halfRe[b];
            fullIm[N_FFT - b] = -halfIm[b];
        }
        fft.transform(fullRe, fullIm, true);
    }

    private static void lowpass(float[] data, float cutoffHz, int rate) {
        double cutoff = Math.max(200.0, Math.min(cutoffHz, rate / 2.0 - 100.0));
        double alpha = Math.exp(-2.0 * Math.PI * cutoff / rate);
        double y = 0.0;
        for (int i = 0; i < data.length; i++) {
            y = (1.0 - alpha) * data[i] + alpha * y;
            data[i] = (float) y;
        }
    }

    private static float[] mono(float[][] data) {
        float[] mono = new float[data[0].length];
        for (float[] channel : data) {
            for (int i = 0; i < channel.length; i++) {
                mono[i] += channel[i];
            }
        }
        for (int i = 0; i < mono.length; i++) {
            mono[i] /= data.length;
        }
        return mono;
    }

    private static double rms(float[][] data) {
        double sum = 0.0;
        long count = 0;
        for (float[] channel : data) {
            for (float value : channel) {
                sum += value * value;
            }
            count += channel.length;
        }
        return count == 0 ? 0.0 : Math.sqrt(sum / count);
    }

    private static void matchLoudness(float[][] data, double sourceRms) {
        double targetRms = rms(data);
        if (sourceRms > 1e-6 && targetRms > 1e-6) {
            float gain = (float) (sourceRms / targetRms);
            for (float[] channel : data) {
                for (int i = 0; i < channel.length; i++) {
                    channel[i] *= gain;
                }
            }
        }
        float peak = 0f;
        for (float[] channel : data) {
            for (float value : channel) {
                peak = Math.max(peak, Math.abs(value));
            }
        }
        if (peak > PEAK_LIMIT) {
            float gain = PEAK_LIMIT / peak;
            for (float[] channel : data) {
                for (int i = 0; i < channel.length; i++) {
                    channel[i] *= gain;
                }
            }
        }
    }

    private static float framePitch(float[] mag, float peak, int rate) {
        final int low = Math.max(1, (int) Math.ceil(40.0 * N_FFT / rate));
        final int high = Math.min(BINS - 2, (int) Math.floor(1200.0 * N_FFT / rate));
        float bestFreq = 0f;
        float bestMag = 0f;
        for (int i = low; i <= high; i++) {
            if (mag[i] >= mag[i - 1] && mag[i] >= mag[i + 1] && mag[i] > 0.04f * peak && mag[i] > bestMag) {
                bestMag = mag[i];
                bestFreq = i * (float) rate / N_FFT;
            }
        }
        return bestFreq;
    }

    /**
     * v8.detect_pitch 的 Java 版：整段静态 f0，用于短切片。
     */
    private static float detectPitch(float[] samples, int rate) {
        int n = 2048;
        while (n < samples.length) {
            n <<= 1;
        }
        float[] x = new float[n];
        System.arraycopy(samples, 0, x, 0, samples.length);
        double mean = 0.0;
        for (float value : x) {
            mean += value;
        }
        mean /= n;
        for (int i = 0; i < n; i++) {
            x[i] = (float) ((x[i] - mean) * (0.5 - 0.5 * Math.cos(2.0 * Math.PI * i / (n - 1))));
        }

        Fft fft = fft(n);
        float[] re = new float[n];
        float[] im = new float[n];
        System.arraycopy(x, 0, re, 0, n);
        fft.transform(re, im, false);

        int low = Math.max(0, (int) Math.ceil(30.0 * n / rate));
        int high = Math.min(n / 2, (int) Math.floor(2500.0 * n / rate));
        int size = high - low + 1;
        if (size <= 2) {
            return 0f;
        }
        float[] normalized = new float[size];
        float max = 0f;
        for (int i = 0; i < size; i++) {
            float m = (float) Math.sqrt(re[low + i] * re[low + i] + im[low + i] * im[low + i]);
            normalized[i] = m;
            max = Math.max(max, m);
        }
        if (max <= 0f) {
            return 0f;
        }
        float meanNorm = 0f;
        for (int i = 0; i < size; i++) {
            normalized[i] /= max;
            meanNorm += normalized[i];
        }
        meanNorm /= size;

        List<Integer> peaks = new ArrayList<>();
        for (int i = 1; i < size - 1; i++) {
            if (normalized[i] >= normalized[i - 1] && normalized[i] >= normalized[i + 1] && normalized[i] > 0.08f) {
                peaks.add(i);
            }
        }
        if (peaks.isEmpty()) {
            return 0f;
        }
        peaks.sort((a, b) -> Float.compare(normalized[b], normalized[a]));
        if (peaks.size() > 12) {
            peaks = peaks.subList(0, 12);
        }

        float strongest = (low + peaks.get(0)) * (float) rate / n;
        float bestPoly = 0f;
        for (int p = 1; p < peaks.size(); p++) {
            int index = peaks.get(p);
            float f = (low + index) * (float) rate / n;
            if (normalized[index] >= 0.6f && !harmonicRelated(f, strongest)) {
                bestPoly = Math.max(bestPoly, f);
            }
        }
        if (bestPoly > 0f) {
            return Math.max(strongest, bestPoly);
        }

        float[] subs = new float[3];
        int subCount = 0;
        for (int divisor = 2; divisor <= 4; divisor++) {
            float target = strongest / divisor;
            int l = Math.max(0, (int) Math.ceil(target * 0.94 * n / rate) - low);
            int h = Math.min(size - 1, (int) Math.floor(target * 1.06 * n / rate) - low);
            if (h <= l) {
                continue;
            }
            int best = l;
            for (int i = l + 1; i <= h; i++) {
                if (normalized[i] > normalized[best]) {
                    best = i;
                }
            }
            if (normalized[best] >= 0.8f) {
                subs[subCount++] = (low + best) * (float) rate / n;
            }
        }
        if (subCount > 0) {
            float min = subs[0];
            for (int i = 1; i < subCount; i++) {
                min = Math.min(min, subs[i]);
            }
            return min;
        }
        return strongest;
    }

    private static boolean harmonicRelated(float frequency, float base) {
        float ratio = frequency / base;
        for (int k = 1; k <= 6; k++) {
            if (Math.abs(ratio - k) <= 0.04f * k || Math.abs(ratio - 1.0f / k) <= 0.04f / k) {
                return true;
            }
        }
        return false;
    }

    private static Fft fft(int n) {
        return FFT_CACHE.computeIfAbsent(n, Fft::new);
    }

    private static final Map<Integer, Fft> FFT_CACHE = new ConcurrentHashMap<>();

    /** 迭代式 radix-2 复数 FFT；正变换用 e^-i，逆变换含 1/n 归一化。 */
    private static final class Fft {
        private final int n;
        private final int[] reversed;
        private final float[] cos;
        private final float[] sin;

        Fft(int n) {
            this.n = n;
            this.reversed = new int[n];
            int bits = Integer.numberOfTrailingZeros(n);
            for (int i = 0; i < n; i++) {
                reversed[i] = Integer.reverse(i) >>> (32 - bits);
            }
            this.cos = new float[n / 2];
            this.sin = new float[n / 2];
            for (int i = 0; i < n / 2; i++) {
                double angle = 2.0 * Math.PI * i / n;
                cos[i] = (float) Math.cos(angle);
                sin[i] = (float) Math.sin(angle);
            }
        }

        void transform(float[] re, float[] im, boolean inverse) {
            for (int i = 0; i < n; i++) {
                int j = reversed[i];
                if (j > i) {
                    float t = re[i];
                    re[i] = re[j];
                    re[j] = t;
                    t = im[i];
                    im[i] = im[j];
                    im[j] = t;
                }
            }
            for (int size = 2; size <= n; size <<= 1) {
                int half = size >> 1;
                int step = n / size;
                for (int i = 0; i < n; i += size) {
                    for (int j = 0; j < half; j++) {
                        int k = j * step;
                        float wr = cos[k];
                        float wi = inverse ? sin[k] : -sin[k];
                        int a = i + j;
                        int b = a + half;
                        float xr = re[b] * wr - im[b] * wi;
                        float xi = re[b] * wi + im[b] * wr;
                        re[b] = re[a] - xr;
                        im[b] = im[a] - xi;
                        re[a] += xr;
                        im[a] += xi;
                    }
                }
            }
            if (inverse) {
                float scale = 1f / n;
                for (int i = 0; i < n; i++) {
                    re[i] *= scale;
                    im[i] *= scale;
                }
            }
        }
    }
}
