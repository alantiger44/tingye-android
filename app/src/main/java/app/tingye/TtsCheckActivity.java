package app.tingye;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;

import java.util.ArrayList;
import java.util.Arrays;

/**
 * 系统设置和阅读器会向朗读引擎询问：有哪些语言、试听用什么句子、缺语音包时去哪里下载。
 * 这里只回答这些问题，不显示界面（下载翻译包时打开听页的翻译包页面）。
 */
public class TtsCheckActivity extends Activity {

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent in = getIntent();
        String a = in == null || in.getAction() == null ? "" : in.getAction();
        switch (a) {
            case TextToSpeech.Engine.ACTION_CHECK_TTS_DATA: {
                Intent r = new Intent();
                r.putStringArrayListExtra(TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES, new ArrayList<>(Arrays.asList("jpn-JPN", "eng-USA", "zho-CHN")));
                r.putStringArrayListExtra(TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES, new ArrayList<>());
                setResult(TextToSpeech.Engine.CHECK_VOICE_DATA_PASS, r);
                break;
            }
            case "android.speech.tts.engine.GET_SAMPLE_TEXT": {
                String lang = Global.norm(in.getStringExtra("language"));
                String s = "ja".equals(lang) ? Global.SAMPLE_JA : "en".equals(lang) ? Global.SAMPLE_EN : Global.SAMPLE_ZH;
                setResult(TextToSpeech.LANG_AVAILABLE, new Intent().putExtra("sampleText", s));
                break;
            }
            case TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA:
                startActivity(new Intent(this, GlobalActivity.class).putExtra("section", "models"));
                break;
            default:
                break;
        }
        finish();
    }
}
