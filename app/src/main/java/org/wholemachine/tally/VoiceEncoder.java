package org.wholemachine.tally;

import de.sciss.jump3r.mp3.*;
import de.sciss.jump3r.mpg.Common;
import de.sciss.jump3r.mpg.Interface;
import de.sciss.jump3r.mpg.MPGLib;

/** Streaming MPEG-2 Layer III. Only the writer thread owns this encoder. */
final class VoiceEncoder implements AutoCloseable {
    private final Lame lame = new Lame();
    private final LameGlobalFlags flags;
    private final int channels;
    private int[] pcm = new int[4800];
    final byte[] output = new byte[32768];

    VoiceEncoder(int inputRate, int channels, int kbps) {
        this.channels = channels;
        // Use the core directly. The desktop convenience wrapper imports javax.sound.
        GainAnalysis gain = new GainAnalysis();
        BitStream bits = new BitStream();
        Presets presets = new Presets();
        QuantizePVT tables = new QuantizePVT();
        Quantize quantize = new Quantize();
        VBRTag tags = new VBRTag();
        Version version = new Version();
        ID3Tag id3 = new ID3Tag();
        Reservoir reservoir = new Reservoir();
        Takehiro huffman = new Takehiro();
        MPGLib mpg = new MPGLib();
        Interface api = new Interface();
        Common common = new Common();
        lame.setModules(gain, bits, presets, tables, quantize, tags, version, id3, mpg);
        bits.setModules(gain, mpg, version, tags);
        id3.setModules(bits, version);
        presets.setModules(lame);
        quantize.setModules(bits, reservoir, tables, huffman);
        tables.setModules(huffman, reservoir, lame.enc.psy);
        reservoir.setModules(bits);
        huffman.setModules(tables);
        tags.setModules(lame, bits, version);
        mpg.setModules(api, common);
        api.setModules(tags, common);
        flags = lame.lame_init();
        flags.num_channels = 1;
        flags.mode = MPEGMode.MONO;
        flags.in_samplerate = inputRate;
        flags.out_samplerate = 24000;
        flags.brate = kbps;
        flags.VBR = VbrMode.vbr_off;
        flags.quality = 5;
        flags.bWriteVbrTag = false;
        flags.write_id3tag_automatic = false;
        flags.findReplayGain = false;
        if (lame.lame_init_params(flags) < 0 || flags.out_samplerate != 24000 || flags.brate != kbps)
            throw new IllegalArgumentException("MP3 format unavailable");
    }

    int encode(byte[] data, int off, int len) {
        int count = len / (2 * channels);
        if (pcm.length < count) pcm = new int[count];
        for (int i = 0; i < count; i++) {
            int v = (data[off] & 255) | (data[off + 1] << 8);
            if (channels == 2) v = (v + ((data[off + 2] & 255) | (data[off + 3] << 8))) / 2;
            pcm[i] = v << 16;
            off += 2 * channels;
        }
        return checked(lame.lame_encode_buffer_int(flags, pcm, pcm, count, output, 0, output.length));
    }

    int flush() { return checked(lame.lame_encode_flush(flags, output, 0, output.length)); }

    private static int checked(int n) {
        if (n < 0) throw new IllegalStateException("MP3 encoding failed (" + n + ")");
        return n;
    }
    @Override public void close() { lame.lame_close(flags); }
}
