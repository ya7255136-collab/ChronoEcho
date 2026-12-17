package com.feiyu.chronoecho.video;

import org.bytedeco.ffmpeg.global.avutil;
import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.bytedeco.javacv.Frame;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ShortBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 阶段 95：视频解码冒烟测试（JavaCV + FFmpeg 原生库，视频帧 + 音频）。
 * 只有本机存在测试视频时运行（环境变量 CHRONOECHO_TEST_VIDEO 指向一个视频文件）；否则跳过。
 */
class VideoDecodeTest {

    @Test
    void decodesVideoFramesAndAudioWithFfmpeg() throws Exception {
        String path = System.getenv("CHRONOECHO_TEST_VIDEO");
        if (path == null || path.isEmpty()) {
            path = "C:/AI/tmp/vj/flower.mp4";
        }
        File file = new File(path);
        Assumptions.assumeTrue(file.isFile(), "no sample video at " + path);

        FFmpegFrameGrabber g = new FFmpegFrameGrabber(file);
        g.setPixelFormat(avutil.AV_PIX_FMT_RGBA);
        g.start();
        int ow = g.getImageWidth();
        int oh = g.getImageHeight();
        g.stop();
        assertTrue(ow > 0 && oh > 0, "source size");
        double scale = Math.min(1.0, Math.min(1280.0 / ow, 720.0 / oh));
        int tw = Math.max(2, ((int) Math.round(ow * scale)) & ~1);
        int th = Math.max(2, ((int) Math.round(oh * scale)) & ~1);
        g.setImageWidth(tw);
        g.setImageHeight(th);
        g.start();
        try {
            int frames = 0;
            while (frames < 3) {
                Frame f = g.grabImage();
                if (f == null) {
                    break;
                }
                frames++;
                assertTrue(f.image != null && f.image.length > 0 && f.image[0] instanceof ByteBuffer, "frame buffer");
                ByteBuffer buf = (ByteBuffer) f.image[0];
                int stride = f.imageStride > 0 ? f.imageStride : tw * 4;
                buf.rewind();
                byte[] row = new byte[tw * 4];
                ByteBuffer packed = ByteBuffer.allocateDirect(tw * th * 4);
                for (int y = 0; y < th; y++) {
                    buf.position(y * stride);
                    buf.get(row);
                    packed.put(row);
                }
                assertEquals(tw * th * 4, packed.position(), "packed frame size");
            }
            assertTrue(frames >= 2, "decoded at least 2 frames");
        } finally {
            g.stop();
        }

        FFmpegFrameGrabber ga = new FFmpegFrameGrabber(file);
        ga.setSampleFormat(avutil.AV_SAMPLE_FMT_S16);
        ga.setSampleRate(44100);
        ga.setAudioChannels(2);
        ga.start();
        try {
            boolean gotAudio = false;
            for (int i = 0; i < 5 && !gotAudio; i++) {
                Frame f = ga.grabSamples();
                if (f != null && f.samples != null && f.samples.length > 0 && f.samples[0] instanceof ShortBuffer sb) {
                    gotAudio = sb.remaining() > 0;
                }
            }
            assertTrue(gotAudio, "decoded audio samples");
        } finally {
            ga.stop();
        }
    }
}
