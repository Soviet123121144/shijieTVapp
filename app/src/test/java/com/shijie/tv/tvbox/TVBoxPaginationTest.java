package com.shijie.tv.tvbox;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class TVBoxPaginationTest {
    @Test
    public void parsesJsonPaginationMetadata() throws Exception {
        String json = "{\"page\":2,\"pagecount\":7,\"limit\":20,\"total\":132,\"list\":[]}";

        TVBoxContentParser.Page page = TVBoxContentParser.parsePage(json, "json", "JSON");

        assertEquals(2, page.page);
        assertEquals(7, page.pageCount);
        assertEquals(20, page.pageSize);
        assertEquals(132, page.total);
    }

    @Test
    public void parsesNestedJsonPaginationMetadata() throws Exception {
        String json = "{\"data\":{\"pageIndex\":4,\"totalPage\":8,\"pageSize\":30,\"totalCount\":221,\"list\":[]}}";

        TVBoxContentParser.Page page = TVBoxContentParser.parsePage(json, "json", "JSON");

        assertEquals(4, page.page);
        assertEquals(8, page.pageCount);
        assertEquals(30, page.pageSize);
        assertEquals(221, page.total);
    }

    @Test
    public void parsesXmlPaginationMetadata() throws Exception {
        String xml = "<rss><list page=\"3\" pagecount=\"9\" pagesize=\"20\" recordcount=\"171\"></list></rss>";

        TVBoxContentParser.Page page = TVBoxContentParser.parsePage(xml, "xml", "XML");

        assertEquals(3, page.page);
        assertEquals(9, page.pageCount);
        assertEquals(20, page.pageSize);
        assertEquals(171, page.total);
    }
}
