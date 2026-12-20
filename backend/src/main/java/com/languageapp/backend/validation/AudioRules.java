package com.languageapp.backend.validation;

import com.languageapp.backend.dto.request.ExerciseImportRequest;
import com.languageapp.backend.exception.BadRequestException;

import java.net.URI;
import java.util.Set;

/**
 * Import-only syntax checks. Never fetch an administrator-supplied URL.
 */
public final class AudioRules {
    private AudioRules() {
    }

    public static void validate(ExerciseImportRequest exercise) {
        var content = exercise.getContent();
        String source = exercise.getAudioUrl();
        if (source == null) {
            for (String key : content.keySet())
                if (key.startsWith("audio")) fail("content." + key, "hangforrás nélkül nem használható");
            return;
        }
        if (!safeUrl(source)) fail("audioUrl",
                "engedélyezett HTTPS Cloudinary vagy saját /media/audio/ URL, mp3, wav, ogg vagy m4a fájl szükséges");
        for (String key : new String[]{"audioTranscript", "audioAlternative", "audioLang", "audioAlternativeLang"}) {
            if (!(content.get(key) instanceof String value) || value.isBlank() || value.length() > 10000)
                fail("content." + key, "nem üres, legfeljebb 10000 karakteres szöveg szükséges");
        }
        for (String key : new String[]{"audioLang", "audioAlternativeLang"}) {
            try {
                CurriculumRules.language(content.get(key));
            } catch (BadRequestException invalid) {
                fail("content." + key, "érvényes nyelvjelölés szükséges");
            }
        }
        if (content.containsKey("audioUrl")) fail("content.audioUrl", "az audioUrl a feladat felső szintjére tartozik");
    }

    public static boolean safeUrl(String value) {
        if (value == null || value.isEmpty() || value.length() > 4096 ||
                value.chars().anyMatch(c -> c <= 32 || c == 127 || c == '\\')) return false;
        try {
            URI uri = new URI(value);
            if (uri.getRawFragment() != null || uri.getRawUserInfo() != null) return false;
            if (uri.isAbsolute()) {
                if (!"https".equals(uri.getScheme()) || !"res.cloudinary.com".equals(uri.getHost()) ||
                        uri.getPort() != -1) return false;
            } else if (uri.getRawAuthority() != null || !value.startsWith("/media/audio/") ||
                    !uri.normalize().equals(uri) || value.contains("%")) return false;
            String path = uri.getPath();
            int dot = path.lastIndexOf('.');
            return dot >= 0 && Set.of("mp3", "wav", "ogg", "m4a")
                    .contains(path.substring(dot + 1).toLowerCase(java.util.Locale.ROOT));
        } catch (Exception invalid) {
            return false;
        }
    }

    private static void fail(String path, String message) {
        throw new BadRequestException(path + ": " + message + ".");
    }
}
