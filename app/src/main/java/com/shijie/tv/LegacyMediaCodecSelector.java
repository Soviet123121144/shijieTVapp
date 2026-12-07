package com.shijie.tv;

import android.media.MediaCodecList;
import android.os.Build;
import android.util.Log;

import com.google.android.exoplayer2.mediacodec.MediaCodecInfo;
import com.google.android.exoplayer2.mediacodec.MediaCodecSelector;
import com.google.android.exoplayer2.mediacodec.MediaCodecUtil;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class LegacyMediaCodecSelector implements MediaCodecSelector {
    static void installFrameSizeWorkaround() {
        if (Build.VERSION.SDK_INT > 16) return;
        try {
            Field field = MediaCodecUtil.class.getDeclaredField("maxH264DecodableFrameSize");
            field.setAccessible(true);
            if (field.getInt(null) <= 0) field.setInt(null, 1920 * 1088);
        } catch (Exception error) {
            Log.w("ShijieTV", "Unable to install legacy H.264 frame-size workaround", error);
        }
    }

    public List<MediaCodecInfo> getDecoderInfos(String mimeType, boolean requiresSecureDecoder,
                                                 boolean requiresTunnelingDecoder) {
        if (Build.VERSION.SDK_INT > 16) {
            try {
                return MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder);
            } catch (MediaCodecUtil.DecoderQueryException error) {
                return new ArrayList<MediaCodecInfo>();
            }
        }

        ArrayList<MediaCodecInfo> result = new ArrayList<MediaCodecInfo>();
        for (int i = 0; i < MediaCodecList.getCodecCount(); i++) {
            try {
                android.media.MediaCodecInfo codec = MediaCodecList.getCodecInfoAt(i);
                if (codec.isEncoder()) continue;
                String name = codec.getName();
                boolean secure = name.toLowerCase(Locale.US).endsWith(".secure");
                if (requiresSecureDecoder != secure || requiresTunnelingDecoder) continue;
                for (String supportedType : codec.getSupportedTypes()) {
                    if (!supportedType.equalsIgnoreCase(mimeType)) continue;
                    boolean software = isSoftwareCodec(name);
                    result.add(MediaCodecInfo.newInstance(name, mimeType, supportedType, null,
                            !software, software, !software, true, secure));
                    Log.i("ShijieTV", "Legacy decoder candidate: " + name + " for " + mimeType);
                    break;
                }
            } catch (Throwable error) {
                Log.w("ShijieTV", "Skipping broken legacy codec entry " + i, error);
            }
        }
        return result;
    }

    private static boolean isSoftwareCodec(String name) {
        String lower = name.toLowerCase(Locale.US);
        return lower.startsWith("omx.google.") || lower.startsWith("omx.ffmpeg.")
                || lower.startsWith("c2.android.") || lower.contains("software");
    }
}
