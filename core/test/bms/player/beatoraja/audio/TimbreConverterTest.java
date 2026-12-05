package bms.player.beatoraja.audio;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TimbreConverterTest {

    @Test
    void stftRoundTripReconstructsInput() {
        int rate = 44100;
        int frames = 4410;
        float[] input = new float[frames];
        for (int i = 0; i < frames; i++) {
            input[i] = (float) (0.3 * Math.sin(2 * Math.PI * 440 * i / rate));
        }
        float[] output = TimbreConverter.debugRoundTrip(input);
        double error = 0;
        double energy = 0;
        for (int i = 0; i < input.length; i++) {
            error += (output[i] - input[i]) * (output[i] - input[i]);
            energy += input[i] * input[i];
        }
        System.out.println("roundTrip relative error=" + Math.sqrt(error / energy)
                + " inRms=" + Math.sqrt(energy / input.length));
        assertTrue(Math.sqrt(error / energy) < 0.05, "relative error too high");
    }

    @Test
    void shortStereoSliceIsConverted() {
        int rate = 44100;
        int frames = 4410;
        short[] samples = new short[frames * 2];
        for (int i = 0; i < frames; i++) {
            double value = 0.3 * Math.sin(2 * Math.PI * 440 * i / rate)
                    + 0.12 * Math.sin(2 * Math.PI * 880 * i / rate)
                    + 0.06 * Math.sin(2 * Math.PI * 1320 * i / rate);
            samples[2 * i] = (short) Math.round(value * 32767);
            samples[2 * i + 1] = (short) Math.round(value * 32767);
        }
        PCM input = new ShortPCM(2, rate, 0, samples.length, samples);

        TimbreConverter.setEnabled(true);
        long start = System.nanoTime();
        PCM output;
        try {
            output = convertChart(input, "0002.wav");
        } finally {
            TimbreConverter.setEnabled(false);
        }
        long elapsed = (System.nanoTime() - start) / 1_000_000;

        assertTrue(output instanceof ShortPCM);
        assertEquals(2, output.channels);
        assertEquals(rate, output.sampleRate);
        assertTrue(output.len >= samples.length && output.len <= samples.length + 256,
                "length=" + output.len + ", input=" + samples.length);

        short[] converted = (short[]) output.sample;
        double rms = 0;
        for (short value : converted) {
            rms += (double) value * value;
        }
        rms = Math.sqrt(rms / converted.length) / 32768.0;
        assertTrue(rms > 0.02 && rms < 0.5, "rms=" + rms + ", elapsed=" + elapsed + " ms");
        System.out.println("TimbreConverter short: " + elapsed + " ms, rms=" + rms);
    }

    @Test
    void longAudioUsesPerFramePitch() {
        int rate = 8000;
        int frames = rate * 6;
        float[] samples = new float[frames];
        for (int i = 0; i < frames; i++) {
            samples[i] = (float) (0.2 * Math.sin(2 * Math.PI * 220 * i / rate));
        }
        PCM input = new FloatPCM(1, rate, 0, samples.length, samples);

        TimbreConverter.setEnabled(true);
        long start = System.nanoTime();
        PCM output;
        try {
            output = convertChart(input, "0001.wav");
        } finally {
            TimbreConverter.setEnabled(false);
        }
        long elapsed = (System.nanoTime() - start) / 1_000_000;

        assertTrue(output instanceof FloatPCM);
        assertEquals(1, output.channels);
        assertEquals(samples.length, output.len);
        float[] converted = (float[]) output.sample;
        double rms = 0;
        for (float value : converted) {
            assertFalse(Float.isNaN(value) || Float.isInfinite(value));
            rms += value * value;
        }
        rms = Math.sqrt(rms / converted.length);
        assertTrue(rms > 0.01 && rms < 0.5, "rms=" + rms + ", elapsed=" + elapsed + " ms");
        System.out.println("TimbreConverter long: " + elapsed + " ms, rms=" + rms);
    }

    private static PCM convertChart(PCM pcm, String name) {
        TimbreConverter.beginChartLoad();
        try {
            return TimbreConverter.convert(pcm, name);
        } finally {
            TimbreConverter.endChartLoad();
        }
    }
}
