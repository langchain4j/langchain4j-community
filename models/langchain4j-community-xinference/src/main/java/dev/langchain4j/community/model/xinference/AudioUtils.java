package dev.langchain4j.community.model.xinference;

import dev.langchain4j.data.audio.Audio;
import dev.langchain4j.exception.UnsupportedFeatureException;
import java.util.Base64;

class AudioUtils {

    static final String AUDIO_URL_NOT_SUPPORTED = "Xinference does not support audio given by URL; it needs the audio"
            + " content. Create the audio from the content of a file or from its bytes, for example"
            + " Audio.builder().binaryData(bytes).mimeType(mimeType).build()";

    private AudioUtils() {}

    static byte[] audioByteArray(Audio audio) {
        if (audio.binaryData() != null && audio.binaryData().length != 0) {
            return audio.binaryData();
        }
        if (audio.base64Data() != null && !audio.base64Data().isBlank()) {
            try {
                return Base64.getDecoder().decode(audio.base64Data());
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Invalid base-64 data provided", e);
            }
        }
        if (audio.url() == null) {
            throw new IllegalArgumentException("The audio has neither binary data, base64 data nor a URL");
        }
        throw new UnsupportedFeatureException(AUDIO_URL_NOT_SUPPORTED);
    }

    static String audioFileName(Audio audio) {
        return "audio" + extension(audio.mimeType());
    }

    private static String extension(String mimeType) {
        if (mimeType == null) {
            return "";
        }
        return switch (mimeType) {
            case "audio/flac" -> ".flac";
            case "audio/mpeg", "audio/mp3" -> ".mp3";
            case "audio/mp4", "audio/m4a", "audio/x-m4a" -> ".m4a";
            case "audio/ogg" -> ".ogg";
            case "audio/opus" -> ".opus";
            case "audio/aac" -> ".aac";
            case "audio/webm" -> ".webm";
            case "audio/wav", "audio/x-wav", "audio/wave" -> ".wav";
            default -> "";
        };
    }

    static String mimeType(String responseFormat) {
        return switch (responseFormat) {
            case "mp3" -> "audio/mpeg";
            case "opus" -> "audio/opus";
            case "aac" -> "audio/aac";
            case "flac" -> "audio/flac";
            case "ogg" -> "audio/ogg";
            case "pcm" -> "audio/pcm";
            case "wav" -> "audio/wav";
            default -> throw new IllegalArgumentException("Unsupported response format: " + responseFormat);
        };
    }
}
