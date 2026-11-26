package com.vv.authenticator;

import android.graphics.Bitmap;

import androidx.camera.core.ImageProxy;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;

/**
 * 用 ZXing 识别二维码：一帧相机画面，或一张相册图片。
 */
public final class QrDecoder {

    private QrDecoder() {
    }

    private static Map<DecodeHintType, Object> hints() {
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, Arrays.asList(BarcodeFormat.QR_CODE));
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        hints.put(DecodeHintType.CHARACTER_SET, "UTF-8");
        return hints;
    }

    /** 识别相机的一帧（YUV_420_888），失败返回 null。 */
    public static String decode(ImageProxy image) {
        try {
            ImageProxy.PlaneProxy plane = image.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer();
            int rowStride = plane.getRowStride();
            int pixelStride = plane.getPixelStride();
            int width = image.getWidth();
            int height = image.getHeight();
            if (width <= 0 || height <= 0 || rowStride <= 0) {
                return null;
            }

            byte[] raw = new byte[rowStride * height];
            buffer.rewind();
            int len = Math.min(buffer.remaining(), raw.length);
            if (len <= 0) {
                return null;
            }
            buffer.get(raw, 0, len);

            byte[] y = new byte[width * height];
            for (int row = 0; row < height; row++) {
                int src = row * rowStride;
                int dst = row * width;
                if (pixelStride == 1) {
                    int copy = Math.min(width, len - src);
                    if (copy > 0) {
                        System.arraycopy(raw, src, y, dst, copy);
                    }
                } else {
                    for (int col = 0; col < width; col++) {
                        int idx = src + col * pixelStride;
                        if (idx < len) {
                            y[dst + col] = raw[idx];
                        }
                    }
                }
            }

            int w = width;
            int h = height;
            int rotation = image.getImageInfo().getRotationDegrees();
            if (rotation == 90) {
                y = rotate90(y, w, h);
                w = height;
                h = width;
            } else if (rotation == 180) {
                y = rotate180(y, w, h);
            } else if (rotation == 270) {
                y = rotate270(y, w, h);
                w = height;
                h = width;
            }

            PlanarYUVLuminanceSource source = new PlanarYUVLuminanceSource(y, w, h, 0, 0, w, h, false);
            BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(source));
            Result result = new MultiFormatReader().decode(bitmap, hints());
            return result == null ? null : result.getText();
        } catch (Throwable t) {
            return null;
        }
    }

    /** 识别一张位图，失败返回 null（自动尝试反色）。 */
    public static String decodeBitmap(Bitmap bitmap) {
        if (bitmap == null) {
            return null;
        }
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        if (w <= 0 || h <= 0) {
            return null;
        }
        int[] pixels = new int[w * h];
        try {
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
        } catch (Throwable t) {
            return null;
        }
        String text = tryPixels(pixels, w, h);
        if (text != null) {
            return text;
        }
        int[] inverted = new int[pixels.length];
        for (int i = 0; i < pixels.length; i++) {
            inverted[i] = pixels[i] ^ 0x00FFFFFF;
        }
        return tryPixels(inverted, w, h);
    }

    private static String tryPixels(int[] pixels, int w, int h) {
        try {
            RGBLuminanceSource source = new RGBLuminanceSource(w, h, pixels);
            BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(source));
            Result result = new MultiFormatReader().decode(bitmap, hints());
            return result == null ? null : result.getText();
        } catch (Throwable t) {
            return null;
        }
    }

    private static byte[] rotate90(byte[] src, int w, int h) {
        byte[] out = new byte[w * h];
        int newW = h;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                out[x * newW + (h - 1 - y)] = src[y * w + x];
            }
        }
        return out;
    }

    private static byte[] rotate180(byte[] src, int w, int h) {
        byte[] out = new byte[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                out[(h - 1 - y) * w + (w - 1 - x)] = src[y * w + x];
            }
        }
        return out;
    }

    private static byte[] rotate270(byte[] src, int w, int h) {
        byte[] out = new byte[w * h];
        int newW = h;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                out[(w - 1 - x) * newW + y] = src[y * w + x];
            }
        }
        return out;
    }
}
