package com.shijie.tv.model;

public class SourceRecord {
    /** 配置来源：manifest（远端清单）/ builtin（内置兜底）/ user（用户手动添加） */
    public static final String ORIGIN_MANIFEST = "manifest";
    public static final String ORIGIN_BUILTIN = "builtin";
    public static final String ORIGIN_USER = "user";

    public String id = "";
    public String name = "未命名配置";
    public String presetName = "";
    public String url = "";
    public String resolvedUrl = "";
    public String rawConfig = "";
    public String state = "未加载";
    public boolean active;
    public long updatedAt;
    public long autoRefreshAttemptAt;
    public long revision;
    public String origin = ORIGIN_USER;
    /** 多仓展开出来的子源记下父仓地址，父仓从清单消失时一并清理。 */
    public String parentUrl = "";
    /** 健康分 0-100，-1 表示尚未探测。 */
    public int healthScore = -1;
    public long healthCheckedAt;
    public int lastItemCount;
    public long lastLatencyMs;
    public String healthNote = "";
    public transient int syncGeneration;

    public boolean isManifestSource() { return ORIGIN_MANIFEST.equals(origin); }

    public boolean isBuiltinSource() { return ORIGIN_BUILTIN.equals(origin); }
}