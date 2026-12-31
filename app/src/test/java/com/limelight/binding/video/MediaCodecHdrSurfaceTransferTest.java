package com.limelight.binding.video;

import android.media.MediaFormat;

import com.limelight.nvstream.jni.MoonBridge;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * Unit tests for {@link MediaCodecDecoderRenderer#resolveActiveHdrSurfaceTransfer}, verifying
 * HDR PixelCopy surface transfer detection across direct 10-bit HDR, 10-bit SDR with PQ/HLG
 * decoder dataspace, 8-bit SDR, and Vulkan swapchains.
 */
public class MediaCodecHdrSurfaceTransferTest {

    @Test
    public void eightBitStreamAlwaysReturnsSdr() {
        assertEquals(0, MediaCodecDecoderRenderer.resolveActiveHdrSurfaceTransfer(
                false, false, false,
                MoonBridge.VIDEO_FORMAT_H265,
                Boolean.TRUE, true,
                MediaFormat.COLOR_TRANSFER_ST2084,
                MediaFormat.COLOR_TRANSFER_ST2084));
    }

    @Test
    public void tenBitStreamWithHostHdrOffStillDetectsDecoderPqOrHlgDataspace() {
        // Stream asked for HDR (or 10-bit SDR) while Windows HDR is OFF, yet the 10-bit
        // decoder/bitstream still tags output P010 buffers with ST2084 or HLG.
        assertEquals(MediaFormat.COLOR_TRANSFER_ST2084,
                MediaCodecDecoderRenderer.resolveActiveHdrSurfaceTransfer(
                        false, false, false,
                        MoonBridge.VIDEO_FORMAT_H265_MAIN10,
                        Boolean.FALSE, true,
                        MediaFormat.COLOR_TRANSFER_ST2084,
                        MediaFormat.COLOR_TRANSFER_ST2084));

        assertEquals(MediaFormat.COLOR_TRANSFER_HLG,
                MediaCodecDecoderRenderer.resolveActiveHdrSurfaceTransfer(
                        false, false, false,
                        MoonBridge.VIDEO_FORMAT_AV1_MAIN10,
                        Boolean.FALSE, false,
                        MediaFormat.COLOR_TRANSFER_HLG,
                        MediaFormat.COLOR_TRANSFER_ST2084));
    }

    @Test
    public void tenBitSdrWithExplicitSdrOrUnknownTransferReturnsZero() {
        assertEquals(0, MediaCodecDecoderRenderer.resolveActiveHdrSurfaceTransfer(
                false, false, false,
                MoonBridge.VIDEO_FORMAT_H265_MAIN10,
                Boolean.FALSE, true,
                MediaFormat.COLOR_TRANSFER_SDR_VIDEO,
                MediaFormat.COLOR_TRANSFER_ST2084));

        assertEquals(0, MediaCodecDecoderRenderer.resolveActiveHdrSurfaceTransfer(
                false, false, false,
                MoonBridge.VIDEO_FORMAT_H265_MAIN10,
                Boolean.FALSE, false,
                null,
                MediaFormat.COLOR_TRANSFER_ST2084));
    }

    @Test
    public void tenBitActiveHdrOrPendingAssumesHdrReturnsStreamTransfer() {
        assertEquals(MediaFormat.COLOR_TRANSFER_ST2084,
                MediaCodecDecoderRenderer.resolveActiveHdrSurfaceTransfer(
                        false, false, false,
                        MoonBridge.VIDEO_FORMAT_H265_MAIN10,
                        Boolean.TRUE, true,
                        null,
                        MediaFormat.COLOR_TRANSFER_ST2084));

        assertEquals(MediaFormat.COLOR_TRANSFER_HLG,
                MediaCodecDecoderRenderer.resolveActiveHdrSurfaceTransfer(
                        false, false, false,
                        MoonBridge.VIDEO_FORMAT_H265_MAIN10,
                        null, true,
                        null,
                        MediaFormat.COLOR_TRANSFER_HLG));
    }

    @Test
    public void vulkanSwapchainStateTakesPrecedenceOverDecoderTransfer() {
        // Vulkan presenting SDR swapchain -> PixelCopy sees SDR even if decoder output is PQ.
        assertEquals(0, MediaCodecDecoderRenderer.resolveActiveHdrSurfaceTransfer(
                true, false, false,
                MoonBridge.VIDEO_FORMAT_H265_MAIN10,
                Boolean.FALSE, true,
                MediaFormat.COLOR_TRANSFER_ST2084,
                MediaFormat.COLOR_TRANSFER_ST2084));

        // Vulkan tone-mapping HDR to SDR -> PixelCopy sees SDR.
        assertEquals(0, MediaCodecDecoderRenderer.resolveActiveHdrSurfaceTransfer(
                true, true, true,
                MoonBridge.VIDEO_FORMAT_H265_MAIN10,
                Boolean.TRUE, true,
                MediaFormat.COLOR_TRANSFER_ST2084,
                MediaFormat.COLOR_TRANSFER_ST2084));

        // Vulkan presenting native HDR swapchain -> PixelCopy sees HDR.
        assertEquals(MediaFormat.COLOR_TRANSFER_ST2084,
                MediaCodecDecoderRenderer.resolveActiveHdrSurfaceTransfer(
                        true, true, false,
                        MoonBridge.VIDEO_FORMAT_H265_MAIN10,
                        Boolean.TRUE, true,
                        null,
                        MediaFormat.COLOR_TRANSFER_ST2084));
    }
}
