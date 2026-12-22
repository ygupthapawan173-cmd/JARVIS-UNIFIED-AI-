package com.jarvis.assistant.data.memory;

import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion = 31)
public class PlatformMemorySearchDeviceTest {
    @Test public void nativeSearchWithSyntheticMixedScriptTerms() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        List<List<String>> docs = Arrays.asList(
                MemorySearchTerms.words("నా పాట Believer"),
                MemorySearchTerms.words("నా యాప్ YouTube"),
                MemorySearchTerms.words("Believer song"));
        assertEquals(Collections.singleton(0),
                PlatformMemorySearch.search(context, docs, MemorySearchTerms.query("Believer పాట")));
        assertEquals(Collections.singleton(1),
                PlatformMemorySearch.search(context, docs, MemorySearchTerms.query("YouTube యాప్")));
    }
}
