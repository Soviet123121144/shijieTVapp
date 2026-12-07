package com.shijie.tv;

import com.google.android.exoplayer2.mediacodec.MediaCodecInfo;
import com.google.android.exoplayer2.mediacodec.MediaCodecSelector;
import com.google.android.exoplayer2.mediacodec.MediaCodecUtil;
import com.shijie.tv.data.PlaybackPreferences;

import java.util.ArrayList;
import java.util.List;

final class PreferredMediaCodecSelector implements MediaCodecSelector {
    private final String mode;
    private final MediaCodecSelector delegate;

    PreferredMediaCodecSelector(String mode, MediaCodecSelector delegate) {
        this.mode = mode;
        this.delegate = delegate == null ? MediaCodecSelector.DEFAULT : delegate;
    }

    public List<MediaCodecInfo> getDecoderInfos(String mimeType, boolean requiresSecureDecoder,
                                                boolean requiresTunnelingDecoder)
            throws MediaCodecUtil.DecoderQueryException {
        List<MediaCodecInfo> available = delegate.getDecoderInfos(
                mimeType, requiresSecureDecoder, requiresTunnelingDecoder);
        ArrayList<MediaCodecInfo> preferred = new ArrayList<MediaCodecInfo>();
        ArrayList<MediaCodecInfo> fallback = new ArrayList<MediaCodecInfo>();
        boolean software = PlaybackPreferences.SOFTWARE.equals(mode);
        for (MediaCodecInfo codec : available) {
            if (software == codec.softwareOnly) preferred.add(codec);
            else fallback.add(codec);
        }
        if (PlaybackPreferences.AUTO.equals(mode)) {
            preferred.clear();
            fallback.clear();
            for (MediaCodecInfo codec : available) {
                if (codec.softwareOnly) fallback.add(codec);
                else preferred.add(codec);
            }
            preferred.addAll(fallback);
            return preferred;
        }
        return preferred.isEmpty() ? available : preferred;
    }
}
