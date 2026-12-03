package com.fongmi.android.tv.music;

/**
 * 榜单卡片模型：插件 getTopLists 返回的分组里的一项。
 * rawJson 为该项的原始 JSON，点卡片进详情时原样回传给插件的 getTopListDetail。
 */
public class MusicTopList {

    /** 分组标题（如“官方榜单”），卡片上作标识。 */
    private String groupTitle;
    private String id;
    private String title;
    private String description;
    private String cover;
    private String rawJson;

    public String getGroupTitle() {
        return groupTitle == null ? "" : groupTitle;
    }

    public void setGroupTitle(String groupTitle) {
        this.groupTitle = groupTitle;
    }

    public String getId() {
        return id == null ? "" : id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getTitle() {
        return title == null ? "" : title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getDescription() {
        return description == null ? "" : description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getCover() {
        return cover == null ? "" : cover;
    }

    public void setCover(String cover) {
        this.cover = cover;
    }

    public String getRawJson() {
        return rawJson == null ? "" : rawJson;
    }

    public void setRawJson(String rawJson) {
        this.rawJson = rawJson;
    }
}
