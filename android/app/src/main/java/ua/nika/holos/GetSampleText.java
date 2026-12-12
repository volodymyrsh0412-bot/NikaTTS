package ua.nika.holos;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;

/** Приклад тексту для кнопки «Відтворити зразок» у налаштуваннях синтезу мовлення. */
public class GetSampleText extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent result = new Intent();
        result.putExtra("sampleText", getString(R.string.sample_text));
        setResult(TextToSpeech.LANG_AVAILABLE, result);
        finish();
    }
}
