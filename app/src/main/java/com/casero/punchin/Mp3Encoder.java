package com.casero.punchin;

import de.sciss.jump3r.mp3.BRHist;
import de.sciss.jump3r.mp3.BitStream;
import de.sciss.jump3r.mp3.GainAnalysis;
import de.sciss.jump3r.mp3.GetAudio;
import de.sciss.jump3r.mp3.ID3Tag;
import de.sciss.jump3r.mp3.Lame;
import de.sciss.jump3r.mp3.LameGlobalFlags;
import de.sciss.jump3r.mp3.MPEGMode;
import de.sciss.jump3r.mp3.Parse;
import de.sciss.jump3r.mp3.Presets;
import de.sciss.jump3r.mp3.Quantize;
import de.sciss.jump3r.mp3.QuantizePVT;
import de.sciss.jump3r.mp3.Reservoir;
import de.sciss.jump3r.mp3.Takehiro;
import de.sciss.jump3r.mp3.VBRTag;
import de.sciss.jump3r.mp3.Version;
import de.sciss.jump3r.mpg.Common;
import de.sciss.jump3r.mpg.Interface;
import de.sciss.jump3r.mpg.MPGLib;

/**
 * Encoder MP3 en Java puro (port de LAME "jump3r"), sin javax.sound,
 * para que funcione en Android. Entrada: PCM 16 bit estéreo.
 */
public final class Mp3Encoder {
    private final Lame lame;
    private final LameGlobalFlags gfp;
    private int[] left = new int[0];
    private int[] right = new int[0];

    public Mp3Encoder(int sampleRate, int bitrateKbps, int quality) {
        lame = new Lame();
        GetAudio gaud = new GetAudio();
        GainAnalysis ga = new GainAnalysis();
        BitStream bs = new BitStream();
        Presets p = new Presets();
        QuantizePVT qupvt = new QuantizePVT();
        Quantize qu = new Quantize();
        VBRTag vbr = new VBRTag();
        Version ver = new Version();
        ID3Tag id3 = new ID3Tag();
        Reservoir rv = new Reservoir();
        Takehiro tak = new Takehiro();
        Parse parse = new Parse();
        new BRHist();
        MPGLib mpg = new MPGLib();
        Interface intf = new Interface();
        Common common = new Common();

        lame.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg);
        bs.setModules(ga, mpg, ver, vbr);
        id3.setModules(bs, ver);
        p.setModules(lame);
        qu.setModules(bs, rv, qupvt, tak);
        qupvt.setModules(tak, rv, lame.enc.psy);
        rv.setModules(bs);
        tak.setModules(qupvt);
        vbr.setModules(lame, bs, ver);
        gaud.setModules(parse, mpg);
        parse.setModules(ver, id3, p);
        mpg.setModules(intf, common);
        intf.setModules(vbr, common);

        gfp = lame.lame_init();
        gfp.num_channels = 2;
        gfp.in_samplerate = sampleRate;
        gfp.out_samplerate = sampleRate;
        gfp.mode = MPEGMode.JOINT_STEREO;
        gfp.brate = bitrateKbps;
        gfp.quality = quality;
        id3.id3tag_init(gfp);
        gfp.write_id3tag_automatic = false;
        gfp.findReplayGain = false;
        int rc = lame.lame_init_params(gfp);
        if (rc < 0) throw new IllegalStateException("LAME init error " + rc);
    }

    /** interleaved: L,R,L,R... ; frames = número de pares. Devuelve bytes escritos en out. */
    public int encode(short[] interleaved, int frames, byte[] out) {
        if (left.length < frames) { left = new int[frames]; right = new int[frames]; }
        for (int i = 0; i < frames; i++) {
            left[i] = interleaved[2 * i] << 16;
            right[i] = interleaved[2 * i + 1] << 16;
        }
        int r = lame.lame_encode_buffer_int(gfp, left, right, frames, out, 0, out.length);
        if (r < 0) throw new IllegalStateException("LAME encode error " + r);
        return r;
    }

    public int flush(byte[] out) {
        return lame.lame_encode_flush(gfp, out, 0, out.length);
    }

    public void close() {
        lame.lame_close(gfp);
    }

    /** Tamaño de buffer de salida seguro para 'frames' frames. */
    public static int outSize(int frames) {
        return (int) (1.25 * frames) + 7200;
    }
}
