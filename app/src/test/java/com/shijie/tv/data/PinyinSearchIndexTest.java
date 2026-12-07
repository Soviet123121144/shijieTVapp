package com.shijie.tv.data;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class PinyinSearchIndexTest {
    @Test
    public void convertsChineseNamesToSearchableInitials() {
        assertEquals("NHSJ", PinyinSearchIndex.initials("你好世界"));
        assertEquals("DJYX2", PinyinSearchIndex.initials("短剧优选2"));
        assertEquals("FDYXQ", PinyinSearchIndex.chineseInitials("风，带有香气"));
        assertEquals("付不出房租就用太太代替吧", PinyinSearchIndex.chineseSearchTerm(
                "MEYD-681 付不出房租就用太太代替吧"));
        assertEquals("DY", PinyinSearchIndex.compositionLetters("中国电影DY"));
    }
}
