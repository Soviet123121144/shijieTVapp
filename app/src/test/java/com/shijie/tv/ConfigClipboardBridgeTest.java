package com.shijie.tv;

import static org.junit.Assert.assertEquals;

import org.junit.After;
import org.junit.Test;

public class ConfigClipboardBridgeTest {
    @After
    public void resetBridge() {
        ConfigClipboardBridge.resetForTests();
    }

    @Test
    public void deliversBufferedComputerTextWhenTheEditorOpens() {
        final String[] received = new String[1];
        ConfigClipboardBridge.submit("https://a.example/config.json\nhttps://中文.example/配置");

        ConfigClipboardBridge.attach(new ConfigClipboardBridge.Listener() {
            public void onText(String text) { received[0] = text; }
        });

        assertEquals("https://a.example/config.json\nhttps://中文.example/配置", received[0]);
    }

    @Test
    public void sendsTextDirectlyToTheVisibleEditor() {
        final String[] received = new String[1];
        ConfigClipboardBridge.Listener listener = new ConfigClipboardBridge.Listener() {
            public void onText(String text) { received[0] = text; }
        };
        ConfigClipboardBridge.attach(listener);

        ConfigClipboardBridge.submit("https://example.com/config?token=a&mode=1");

        assertEquals("https://example.com/config?token=a&mode=1", received[0]);
        ConfigClipboardBridge.detach(listener);
    }
}
