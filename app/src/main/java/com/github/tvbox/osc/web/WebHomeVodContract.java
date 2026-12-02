package com.github.tvbox.osc.web;

import com.github.tvbox.osc.bean.AbsJson;
import com.github.tvbox.osc.bean.AbsSortJson;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.util.ImgUtil;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 1.37 WebHome 移植（B 只搬核心）：把爬虫返回的 JSON 映射成稳定、可传输的 WebHome VOD 契约。
 *
 * <p>与鱼壳原版的区别：输入不再是鱼壳的 {@code Result} bean，而是爬虫（Spider）直接返回的
 * JSON 字符串，由调用方（HomeWebBridge）先调 {@code ApiConfig.get().getCSP(site)} 拿到：
 * <ul>
 *   <li>homeJson：{@code Spider.homeContent(filter)} 的返回，AbsSortJson 形状
 *       {@code {"class":[{"type_id","type_name","type_flag"}],"list":[{@code vod_*}],
 *       "filters":{typeId:[{key,name,value:[{n,v}]}]}}}</li>
 *   <li>categoryJson：{@code Spider.categoryContent(...)} 的返回，AbsJson 形状
 *       {@code {"list":[{@code vod_*}],"page":1,"pagecount":N,"total":N}}</li>
 * </ul>
 * 输出的 JsonObject 结构与鱼壳原版保持一致（模板按原字段读：list、classes、filters、page、
 * pagecount、truncated、capabilities 等），字段名没有自创。
 * <p>detail() 与全部 TMDB 富化方法已按 B 方案砍掉：AVBox 没有对应的 TMDB 模型层，
 * 详情走 AVBox 自身的 DetailActivity。
 */
public final class WebHomeVodContract {

    public static final int VERSION = 1;
    static final int MAX_CONTRACT_BYTES = 768 * 1024;
    private static final int COLLECTION_BUDGET_BYTES = 384 * 1024;
    private static final int HOME_METADATA_BUDGET_BYTES = 128 * 1024;
    static final int MAX_REMOTE_ITEMS = 500;
    static final int MAX_REMOTE_CLASSES = 256;
    static final int MAX_REMOTE_FILTER_GROUPS = 256;
    static final int MAX_REMOTE_FILTERS_PER_GROUP = 64;
    static final int MAX_REMOTE_FILTER_VALUES = 256;
    static final int MAX_REMOTE_EXTEND = 32;

    /** 默认卡片样式比例，与 AVBox ImgUtil 的默认宽高（244x320）一致。 */
    private static final float DEFAULT_RECT_RATIO = 244f / 320f;

    private WebHomeVodContract() {
    }

    /**
     * 首页契约。
     *
     * @param site      当前源
     * @param homeJson  {@code Spider.homeContent(filter)} 返回的 JSON 字符串（可为空）
     * @param isLeanback 是否 TV 模式（调用方用 {@code FmCompat.isLeanback(context)} 算好传进来）
     * @param isLandscape 是否横屏
     * @param suggestedColumns 建议列数
     */
    public static JsonObject home(SourceBean site, String homeJson, boolean isLeanback, boolean isLandscape,
                                  int suggestedColumns) {
        AbsSortJson sort = parseSort(homeJson);
        List<AbsJson.AbsJsonVod> list = sort == null || sort.list == null
                ? new ArrayList<>() : sort.list;
        List<AbsSortJson.AbsJsonClass> types = sort == null || sort.classes == null
                ? new ArrayList<>() : sort.classes;
        LinkedHashMap<String, List<JsonObject>> filterGroups = parseFilters(homeJson);
        ImgUtil.Style style = defaultStyle(site);

        MappingBudget itemBudget = new MappingBudget(COLLECTION_BUDGET_BYTES);
        MappingBudget classBudget = new MappingBudget(HOME_METADATA_BUDGET_BYTES);
        MappingBudget filterBudget = new MappingBudget(HOME_METADATA_BUDGET_BYTES);
        JsonArray mappedItems = items(site, list, style, itemBudget);
        JsonObject root = base(site, isLeanback, isLandscape, suggestedColumns);
        root.add("classes", classes(types, filterGroups, style, classBudget));
        root.add("filters", filters(filterGroups, filterBudget));
        root.add("items", mappedItems);
        root.addProperty("truncated", itemBudget.isTruncated() || classBudget.isTruncated()
                || filterBudget.isTruncated() || list.size() > MAX_REMOTE_ITEMS);
        root.add("capabilities", capabilities(!types.isEmpty(), !filterGroups.isEmpty(), !list.isEmpty()));
        return root;
    }

    /**
     * 分类契约。
     *
     * @param site         当前源
     * @param typeId       分类 id
     * @param page         请求页码（从 1 起）
     * @param filter       是否带筛选
     * @param extend       筛选扩展参数（key → 选中值），可为空
     * @param categoryJson {@code Spider.categoryContent(tid, pg, filter, extend)} 返回的 JSON 字符串（可为空）
     * @param isLeanback   是否 TV 模式
     * @param isLandscape  是否横屏
     * @param suggestedColumns 建议列数
     */
    public static JsonObject category(SourceBean site, String typeId, int page, boolean filter,
                                      Map<String, String> extend, String categoryJson,
                                      boolean isLeanback, boolean isLandscape, int suggestedColumns) {
        AbsJson result = parseList(categoryJson);
        List<AbsJson.AbsJsonVod> list = result == null || result.list == null
                ? new ArrayList<>() : result.list;
        int pageCount = result == null ? 0 : Math.max(0, result.pagecount);
        // 个别爬虫会在分类返回里也带 class，顺手取出来只用于 capabilities.category。
        AbsSortJson sort = parseSort(categoryJson);
        boolean hasClasses = sort != null && sort.classes != null && !sort.classes.isEmpty();

        MappingBudget budget = new MappingBudget();
        int safePage = Math.max(1, page);
        JsonObject root = base(site, isLeanback, isLandscape, suggestedColumns);
        root.add("query", query(typeId, filter, extend));
        root.addProperty("page", safePage);
        root.addProperty("pageCount", pageCount);
        root.addProperty("hasMore", !list.isEmpty() && (pageCount == 0 || pageCount > safePage));
        root.add("items", items(site, list, defaultStyle(site), budget));
        root.addProperty("truncated", budget.isTruncated() || list.size() > MAX_REMOTE_ITEMS);
        root.add("capabilities", capabilities(hasClasses, false, !list.isEmpty()));
        return root;
    }

    // ---- 输入解析（AbsJson / AbsSortJson，与 SourceResultParser 同一套形状） ----

    private static AbsSortJson parseSort(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            return FmCompat.gson().fromJson(json, AbsSortJson.class);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static AbsJson parseList(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            return FmCompat.gson().fromJson(json, AbsJson.class);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /**
     * 解析首页 JSON 顶层的 {@code filters} 对象（AVBox 形状，与
     * {@code SourceResultParser.sortJson} 的解析一致）：
     * {@code {typeId: [{key, name, value: [{n, v}]}]}}，单个对象时也接受。
     * 同时兼容鱼壳形状 {@code {key, name, values: [{name, value, selected}]}}。
     * 返回：typeId → 该分类下的筛选组（每组一个原始 JsonObject）。
     */
    private static LinkedHashMap<String, List<JsonObject>> parseFilters(String json) {
        LinkedHashMap<String, List<JsonObject>> groups = new LinkedHashMap<>();
        if (json == null || json.trim().isEmpty()) return groups;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) return groups;
            JsonObject root = parsed.getAsJsonObject();
            if (!root.has("filters") || !root.get("filters").isJsonObject()) return groups;
            JsonObject filters = root.getAsJsonObject("filters");
            for (Map.Entry<String, JsonElement> entry : filters.entrySet()) {
                String key = limited(entry.getKey(), 256);
                if (key.isEmpty() || groups.containsKey(key)) continue;
                List<JsonObject> group = new ArrayList<>();
                JsonElement value = entry.getValue();
                if (value.isJsonObject()) {
                    group.add(value.getAsJsonObject());
                } else if (value.isJsonArray()) {
                    for (JsonElement element : value.getAsJsonArray()) {
                        if (element.isJsonObject()) group.add(element.getAsJsonObject());
                    }
                }
                if (!group.isEmpty()) groups.put(key, group);
            }
        } catch (RuntimeException ignored) {
        }
        return groups;
    }

    /** 卡片样式：优先用源的 style 字段（ImgUtil.initStyle 解析），否则默认 rect。 */
    private static ImgUtil.Style defaultStyle(SourceBean site) {
        ImgUtil.Style style = null;
        try {
            if (site != null) style = ImgUtil.initStyle(site.getStyle());
        } catch (RuntimeException ignored) {
        }
        return style == null ? new ImgUtil.Style(DEFAULT_RECT_RATIO, "rect") : style;
    }

    private static String limited(String value, int maxLength) {
        String safe = value(value);
        return safe.length() <= maxLength ? safe : safe.substring(0, maxLength);
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }

    private static JsonObject base(SourceBean site, boolean isLeanback, boolean isLandscape, int suggestedColumns) {
        JsonObject root = new JsonObject();
        root.addProperty("version", VERSION);
        root.add("source", source(site));
        root.add("client", client(isLeanback, isLandscape, suggestedColumns));
        return root;
    }

    private static JsonObject source(SourceBean site) {
        JsonObject object = new JsonObject();
        object.addProperty("key", site == null ? "" : limited(site.getKey(), 256));
        object.addProperty("name", site == null ? "" : limited(site.getName(), 512));
        object.addProperty("type", site == null ? 0 : site.getType());
        return object;
    }

    private static JsonObject client(boolean isLeanback, boolean isLandscape, int suggestedColumns) {
        JsonObject object = new JsonObject();
        object.addProperty("isLeanback", isLeanback);
        object.addProperty("isLandscape", isLandscape);
        object.addProperty("suggestedColumns", Math.max(1, suggestedColumns));
        return object;
    }

    private static JsonArray classes(List<AbsSortJson.AbsJsonClass> values,
                                     LinkedHashMap<String, List<JsonObject>> filterGroups,
                                     ImgUtil.Style defaultStyle, MappingBudget budget) {
        JsonArray array = new JsonArray();
        int inspected = 0;
        for (AbsSortJson.AbsJsonClass value : values) {
            if (inspected++ >= MAX_REMOTE_CLASSES) {
                if (values.size() > inspected - 1) budget.truncate();
                break;
            }
            if (value == null) continue;
            if (array.size() >= MAX_REMOTE_CLASSES) break;
            String typeId = value(value.type_id);
            JsonObject object = new JsonObject();
            object.addProperty("typeId", limited(typeId, 256));
            object.addProperty("typeName", limited(value.type_name, 512));
            object.addProperty("typeFlag", limited(value.type_flag, 256));
            // AbsSortJson 没有 folder 信息；AVBox 的分类一律不是文件夹。
            object.addProperty("folder", false);
            object.addProperty("filter", filterGroups.containsKey(typeId));
            object.add("style", style(defaultStyle));
            if (!budget.add(array, object)) break;
        }
        return array;
    }

    private static JsonObject filters(LinkedHashMap<String, List<JsonObject>> groups, MappingBudget budget) {
        JsonObject object = new JsonObject();
        int inspectedGroups = 0;
        for (Map.Entry<String, List<JsonObject>> entry : groups.entrySet()) {
            if (inspectedGroups++ >= MAX_REMOTE_FILTER_GROUPS) break;
            if (!budget.take(new com.google.gson.JsonPrimitive(entry.getKey()))) break;
            JsonArray array = new JsonArray();
            List<JsonObject> group = entry.getValue();
            if (group != null) {
                int inspected = 0;
                for (JsonObject raw : group) {
                    if (inspected++ >= MAX_REMOTE_FILTERS_PER_GROUP) {
                        if (group.size() > inspected - 1) budget.truncate();
                        break;
                    }
                    if (raw == null) continue;
                    if (array.size() >= MAX_REMOTE_FILTERS_PER_GROUP) break;
                    JsonObject mapped = filter(raw, budget);
                    if (mapped == null) break;
                    array.add(mapped);
                }
            }
            object.add(entry.getKey(), array);
        }
        return object;
    }

    /**
     * 单个筛选组 → 契约形状 {@code {key, name, init, values: [{name, value, selected}]}}。
     * 输入 AVBox 形状 {@code {key, name, value: [{n, v}]}} 时：init 取第一个 v，
     * selected 默认选中第一个（与 AVBox SortFilter 无默认选中、模板以 init 为准的行为一致）。
     * 输入已是鱼壳形状（带 values 数组）时原样透传。
     */
    private static JsonObject filter(JsonObject raw, MappingBudget budget) {
        JsonObject object = new JsonObject();
        object.addProperty("key", limited(string(raw, "key"), 64));
        object.addProperty("name", limited(string(raw, "name"), 256));
        JsonArray values = new JsonArray();
        String init = "";
        if (raw.has("values") && raw.get("values").isJsonArray()) {
            int inspected = 0;
            for (JsonElement element : raw.getAsJsonArray("values")) {
                if (inspected++ >= MAX_REMOTE_FILTER_VALUES) {
                    budget.truncate();
                    break;
                }
                if (!element.isJsonObject()) continue;
                if (values.size() >= MAX_REMOTE_FILTER_VALUES) break;
                JsonObject item = new JsonObject();
                item.addProperty("name", limited(string(element.getAsJsonObject(), "name"), 512));
                item.addProperty("value", limited(string(element.getAsJsonObject(), "value"), 512));
                boolean selected = bool(element.getAsJsonObject(), "selected");
                item.addProperty("selected", selected);
                if (selected && init.isEmpty()) init = string(element.getAsJsonObject(), "value");
                if (!budget.add(values, item)) break;
            }
            if (init.isEmpty() && values.size() > 0) {
                init = values.get(0).getAsJsonObject().get("value").getAsString();
            }
        } else if (raw.has("value") && raw.get("value").isJsonArray()) {
            int inspected = 0;
            for (JsonElement element : raw.getAsJsonArray("value")) {
                if (inspected++ >= MAX_REMOTE_FILTER_VALUES) {
                    budget.truncate();
                    break;
                }
                if (!element.isJsonObject()) continue;
                if (values.size() >= MAX_REMOTE_FILTER_VALUES) break;
                JsonObject item = new JsonObject();
                String name = string(element.getAsJsonObject(), "n", "name");
                String val = string(element.getAsJsonObject(), "v", "value");
                item.addProperty("name", limited(name, 512));
                item.addProperty("value", limited(val, 512));
                item.addProperty("selected", values.size() == 0);
                if (values.size() == 0) init = val;
                if (!budget.add(values, item)) break;
            }
        }
        object.addProperty("init", limited(init, 512));
        object.add("values", values);
        if (!budget.take(object)) return null;
        return object;
    }

    private static JsonArray items(SourceBean site, List<AbsJson.AbsJsonVod> values, ImgUtil.Style defaultStyle,
                                   MappingBudget budget) {
        JsonArray array = new JsonArray();
        for (int index = 0; index < values.size() && index < MAX_REMOTE_ITEMS
                && array.size() < MAX_REMOTE_ITEMS; index++) {
            AbsJson.AbsJsonVod value = values.get(index);
            if (value == null) continue;
            JsonObject object = new JsonObject();
            object.addProperty("index", index);
            // kind：AbsJsonVod.action 非空 → action；vod_tag == "folder" 或带 cate → folder；其余 vod。
            // （与 AbsJsonVod.toXmlVideo() 里 tag = "folder" 的判定一致。）
            boolean isAction = !value(value.action).isEmpty();
            boolean isFolder = !isAction && ("folder".equals(value(value.vod_tag))
                    || (value.cate != null && !value.cate.isJsonNull()));
            object.addProperty("kind", isAction ? "action" : isFolder ? "folder" : "vod");
            object.addProperty("vodId", limited(value.vod_id, 2048));
            object.addProperty("siteKey", site == null ? "" : limited(site.getKey(), 256));
            object.addProperty("name", limited(value.vod_name, 512));
            object.addProperty("pic", limited(value.vod_pic, 4096));
            object.addProperty("remarks", limited(value.vod_remarks, 1024));
            object.addProperty("year", limited(value.vod_year, 64));
            object.addProperty("typeName", limited(value.type_name, 256));
            object.addProperty("area", limited(value.vod_area, 256));
            object.addProperty("director", limited(value.vod_director, 1024));
            object.addProperty("actor", limited(value.vod_actor, 2048));
            object.addProperty("content", limited(value.vod_content, 20_000));
            if (isAction) object.addProperty("action", limited(value.action, 4096));
            object.add("style", style(defaultStyle));
            if (!budget.add(array, object)) break;
        }
        return array;
    }

    private static JsonObject style(ImgUtil.Style value) {
        ImgUtil.Style safe = value == null ? new ImgUtil.Style(DEFAULT_RECT_RATIO, "rect") : value;
        float ratio = safe.ratio;
        if (Float.isNaN(ratio) || Float.isInfinite(ratio)) ratio = DEFAULT_RECT_RATIO;
        JsonObject object = new JsonObject();
        object.addProperty("type", limited(safe.type, 32));
        object.addProperty("ratio", ratio);
        return object;
    }

    private static JsonObject capabilities(boolean hasClasses, boolean hasFilters, boolean hasItems) {
        JsonObject object = new JsonObject();
        object.addProperty("category", hasClasses);
        object.addProperty("filters", hasFilters);
        object.addProperty("recommend", hasItems);
        return object;
    }

    private static JsonObject query(String typeId, boolean filter, Map<String, String> extend) {
        JsonObject object = new JsonObject();
        object.addProperty("typeId", limited(typeId, 256));
        object.addProperty("filter", filter);
        JsonObject values = new JsonObject();
        if (extend != null) {
            int count = 0;
            for (Map.Entry<String, String> entry : extend.entrySet()) {
                if (count++ >= MAX_REMOTE_EXTEND) break;
                String key = limited(entry.getKey(), 64);
                if (!key.isEmpty() && !values.has(key)) values.addProperty(key, limited(entry.getValue(), 512));
            }
        }
        object.add("extend", values);
        return object;
    }

    private static String string(JsonObject object, String... keys) {
        if (object == null) return "";
        for (String key : keys) {
            if (!object.has(key) || object.get(key).isJsonNull()) continue;
            try {
                String value = object.get(key).getAsString();
                if (!value.isEmpty()) return value;
            } catch (RuntimeException ignored) {
            }
        }
        return "";
    }

    private static boolean bool(JsonObject object, String name) {
        try {
            return object != null && object.has(name) && object.get(name).getAsBoolean();
        } catch (Exception e) {
            return false;
        }
    }

    private static final class MappingBudget {

        private int remaining;
        private boolean truncated;

        private MappingBudget() {
            this(COLLECTION_BUDGET_BYTES);
        }

        private MappingBudget(int remaining) {
            this.remaining = Math.max(0, remaining);
        }

        private boolean add(JsonArray array, JsonElement value) {
            if (!take(value)) return false;
            array.add(value);
            return true;
        }

        private boolean take(JsonElement value) {
            int bytes = value.toString().getBytes(StandardCharsets.UTF_8).length + 1;
            if (bytes <= remaining) {
                remaining -= bytes;
                return true;
            }
            truncate();
            return false;
        }

        private void truncate() {
            truncated = true;
            remaining = 0;
        }

        private boolean isTruncated() {
            return truncated;
        }
    }
}
