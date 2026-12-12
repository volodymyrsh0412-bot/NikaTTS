package ua.nika.holos;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.nl.languageid.LanguageIdentification;
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions;
import com.google.mlkit.nl.languageid.LanguageIdentifier;

import java.util.concurrent.TimeUnit;

/** Ніка TTS 5: ML Kit — визначення мови речення на телефоні, без інтернету. Лише не з головного потоку. */
final class MlLang {
    private static LanguageIdentifier client;
    private static boolean broken = false;

    private MlLang() { }

    static synchronized String identify(String text) {
        if (broken || android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return "und";
        try {
            if (client == null) {
                client = LanguageIdentification.getClient(
                        new LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.6f).build());
            }
            String tag = Tasks.await(client.identifyLanguage(text), 500, TimeUnit.MILLISECONDS);
            return tag == null ? "und" : tag;
        } catch (java.util.concurrent.TimeoutException e) {
            return "und";
        } catch (Throwable e) {
            broken = true;
            return "und";
        }
    }
}
