package com.fongmi.android.tv.music;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * cheerio 兼容层的 Java 引擎：极简 HTML 解析 + 选择器。
 * 覆盖插件实际用法：load + 标签/类名/id 选择器（含后代组合）+ find/text/attr/each/map/get/length/元素索引与元素包装
 * （包装层在 JS 里，见 MusicFreePrelude 的 __fuzi_cheerio；这里只负责解析与匹配，可单测）。
 * 不依赖 Android；文档注册表有上限（32 个，超限淘汰最旧的），避免插件反复 load 堆积。
 */
public class MusicCheerio {

    private static final Gson GSON = new GsonBuilder().create();
    private static final int MAX_DOCS = 32;

    private static final Set<String> VOID_TAGS = new java.util.HashSet<>();

    static {
        String[] voids = {"area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr"};
        for (String v : voids) VOID_TAGS.add(v);
    }

    /** DOM 节点：tag 为 "#text" 时是文本节点（text 字段）；元素节点 tag 为小写标签名。 */
    public static class Node {
        public String tag;
        public Map<String, String> attrs = new HashMap<>();
        public List<Node> children = new ArrayList<>();
        public String text;
        public Node parent;
        public int id;
    }

    private static class Document {
        Node root;
        Map<Integer, Node> byId = new HashMap<>();
        int nextId = 1;
    }

    private static final LinkedHashMap<Long, Document> DOCS = new LinkedHashMap<>();
    private static long nextDocId = 1;

    private MusicCheerio() {
    }

    /** 解析 HTML，返回文档 id（JS 层 load() 的句柄）。 */
    public static synchronized long parse(String html) {
        Document doc = new Document();
        doc.root = new Node();
        doc.root.tag = "#root";
        doc.root.id = 0;
        doc.byId.put(0, doc.root);
        if (html != null && !html.isEmpty()) parseInto(doc, html);
        long docId;
        synchronized (MusicCheerio.class) {
            docId = nextDocId++;
        }
        synchronized (DOCS) {
            DOCS.put(docId, doc);
            while (DOCS.size() > MAX_DOCS) {
                Long eldest = DOCS.keySet().iterator().next();
                DOCS.remove(eldest);
            }
        }
        return docId;
    }

    /**
     * 选择元素：parentIdsJson 为 JSON 整数数组；含 -1 表示整文档检索（对应 $(selector)），
     * 否则只检索这些父元素的后代（对应 .find(selector)）。返回 JSON 整数数组（文档顺序、去重）。
     */
    public static String select(long docId, String parentIdsJson, String selector) {
        Document doc = getDoc(docId);
        List<Integer> out = new ArrayList<>();
        if (doc == null || selector == null || selector.trim().isEmpty()) return GSON.toJson(out);
        List<Compound> chain = parseSelector(selector.trim());
        if (chain.isEmpty()) return GSON.toJson(out);
        List<Integer> parents = parseIdList(parentIdsJson);
        boolean wholeDoc = parents.contains(-1);
        Set<Integer> seen = new LinkedHashSet<>();
        // 候选（节点，祖先下界）：整文档检索时下界为根；find 时下界为父元素本身（父元素自身不得参与匹配）。
        List<Node[]> pairs = new ArrayList<>();
        if (wholeDoc) {
            List<Node> all = new ArrayList<>();
            collectDescendants(doc.root, all);
            for (Node node : all) pairs.add(new Node[]{node, doc.root});
        } else {
            for (int pid : parents) {
                Node parent = doc.byId.get(pid);
                if (parent == null) continue;
                List<Node> sub = new ArrayList<>();
                collectDescendants(parent, sub);
                for (Node node : sub) pairs.add(new Node[]{node, parent});
            }
        }
        for (Node[] pair : pairs) {
            Node node = pair[0];
            if (node.tag.startsWith("#")) continue;
            if (matchesChain(node, chain, pair[1])) {
                if (seen.add(node.id)) out.add(node.id);
            }
        }
        return GSON.toJson(out);
    }

    /** 元素及其后代的全部文本拼接（cheerio .text() 语义；实体已在解析时解码）。 */
    public static String text(long docId, int id) {
        Document doc = getDoc(docId);
        Node node = doc == null ? null : doc.byId.get(id);
        if (node == null) return "";
        StringBuilder sb = new StringBuilder();
        appendText(node, sb);
        return sb.toString();
    }

    /** 元素属性值；缺失返回 null（与 cheerio 返回 undefined 对应）。 */
    public static String attr(long docId, int id, String name) {
        Document doc = getDoc(docId);
        Node node = doc == null ? null : doc.byId.get(id);
        if (node == null || name == null) return null;
        return node.attrs.get(name.toLowerCase());
    }

    private static Document getDoc(long docId) {
        synchronized (DOCS) {
            return DOCS.get(docId);
        }
    }

    private static List<Integer> parseIdList(String json) {
        List<Integer> out = new ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        try {
            int[] arr = GSON.fromJson(json, int[].class);
            if (arr != null) for (int v : arr) out.add(v);
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void collectDescendants(Node node, List<Node> out) {
        for (Node child : node.children) {
            out.add(child);
            collectDescendants(child, out);
        }
    }

    private static void appendText(Node node, StringBuilder sb) {
        if ("#text".equals(node.tag)) {
            if (node.text != null) sb.append(node.text);
            return;
        }
        for (Node child : node.children) appendText(child, sb);
    }

    /** 选择器链：空格分隔的后代组合；每节 = 可选标签 + 可选 #id + 若干 .class。 */
    private static class Compound {
        String tag = "";
        String id = "";
        List<String> classes = new ArrayList<>();
    }

    private static List<Compound> parseSelector(String selector) {
        List<Compound> chain = new ArrayList<>();
        for (String part : selector.split("\\s+")) {
            if (part.isEmpty()) continue;
            Compound c = new Compound();
            int i = 0;
            StringBuilder tag = new StringBuilder();
            while (i < part.length() && part.charAt(i) != '#' && part.charAt(i) != '.') {
                tag.append(part.charAt(i));
                i++;
            }
            c.tag = tag.toString().toLowerCase();
            if ("*".equals(c.tag)) c.tag = "";
            while (i < part.length()) {
                char mark = part.charAt(i++);
                StringBuilder buf = new StringBuilder();
                while (i < part.length() && part.charAt(i) != '#' && part.charAt(i) != '.') {
                    buf.append(part.charAt(i));
                    i++;
                }
                if (mark == '#') c.id = buf.toString();
                else if (buf.length() > 0) c.classes.add(buf.toString());
            }
            chain.add(c);
        }
        return chain;
    }

    private static boolean matchesCompound(Node node, Compound c) {
        if (!c.tag.isEmpty() && !c.tag.equals(node.tag)) return false;
        if (!c.id.isEmpty() && !c.id.equals(node.attrs.get("id"))) return false;
        if (!c.classes.isEmpty()) {
            String cls = node.attrs.get("class");
            if (cls == null) return false;
            Set<String> have = new java.util.HashSet<>();
            for (String s : cls.split("\\s+")) if (!s.isEmpty()) have.add(s);
            for (String want : c.classes) if (!have.contains(want)) return false;
        }
        return true;
    }

    /**
     * 后代链匹配：最右一节匹配元素本身，往左每节须在祖先链中找到；
     * 祖先 walk 到 stop（含 stop 本身不参与匹配）或文档根即止。
     */
    private static boolean matchesChain(Node node, List<Compound> chain, Node stop) {
        int idx = chain.size() - 1;
        Node cur = node;
        if (!matchesCompound(cur, chain.get(idx))) return false;
        idx--;
        cur = cur.parent;
        while (idx >= 0) {
            boolean found = false;
            while (cur != null && cur != stop && !"#root".equals(cur.tag)) {
                if (matchesCompound(cur, chain.get(idx))) {
                    found = true;
                    break;
                }
                cur = cur.parent;
            }
            if (!found) return false;
            idx--;
            cur = cur.parent;
        }
        return true;
    }

    private static void parseInto(Document doc, String html) {
        List<Node> stack = new ArrayList<>();
        stack.add(doc.root);
        int i = 0;
        int n = html.length();
        while (i < n) {
            char c = html.charAt(i);
            if (c == '<') {
                if (html.startsWith("<!--", i)) {
                    int end = html.indexOf("-->", i + 4);
                    i = end < 0 ? n : end + 3;
                    continue;
                }
                if (i + 1 < n && (html.charAt(i + 1) == '!' || html.charAt(i + 1) == '?')) {
                    int end = html.indexOf('>', i + 2);
                    i = end < 0 ? n : end + 1;
                    continue;
                }
                if (i + 1 < n && html.charAt(i + 1) == '/') {
                    int end = html.indexOf('>', i + 2);
                    if (end < 0) break;
                    String tag = html.substring(i + 2, end).trim().toLowerCase();
                    int sp = tag.indexOf(' ');
                    if (sp >= 0) tag = tag.substring(0, sp);
                    for (int s = stack.size() - 1; s >= 1; s--) {
                        if (stack.get(s).tag.equals(tag)) {
                            while (stack.size() > s) stack.remove(stack.size() - 1);
                            break;
                        }
                    }
                    i = end + 1;
                    continue;
                }
                int end = html.indexOf('>', i + 1);
                if (end < 0) break;
                String inner = html.substring(i + 1, end);
                boolean selfClose = inner.endsWith("/");
                if (selfClose) inner = inner.substring(0, inner.length() - 1);
                Node el = parseTag(doc, inner);
                if (el != null) {
                    Node parent = stack.get(stack.size() - 1);
                    el.parent = parent;
                    parent.children.add(el);
                    if (!selfClose && !VOID_TAGS.contains(el.tag)) stack.add(el);
                }
                i = end + 1;
            } else {
                int next = html.indexOf('<', i);
                if (next < 0) next = n;
                String text = html.substring(i, next);
                if (!text.isEmpty()) {
                    Node t = new Node();
                    t.tag = "#text";
                    t.text = MusicHe.decode(text);
                    t.id = doc.nextId++;
                    doc.byId.put(t.id, t);
                    Node parent = stack.get(stack.size() - 1);
                    t.parent = parent;
                    parent.children.add(t);
                }
                i = next;
            }
        }
    }

    private static Node parseTag(Document doc, String inner) {
        int i = 0;
        int n = inner.length();
        while (i < n && Character.isWhitespace(inner.charAt(i))) i++;
        int start = i;
        while (i < n && !Character.isWhitespace(inner.charAt(i))) i++;
        if (start == i) return null;
        Node el = new Node();
        el.tag = inner.substring(start, i).toLowerCase();
        el.id = doc.nextId++;
        doc.byId.put(el.id, el);
        while (i < n) {
            while (i < n && Character.isWhitespace(inner.charAt(i))) i++;
            if (i >= n) break;
            int ns = i;
            while (i < n && !Character.isWhitespace(inner.charAt(i)) && inner.charAt(i) != '=') i++;
            String name = inner.substring(ns, i).toLowerCase();
            if (name.isEmpty()) {
                i++;
                continue;
            }
            while (i < n && Character.isWhitespace(inner.charAt(i))) i++;
            String value = "";
            if (i < n && inner.charAt(i) == '=') {
                i++;
                while (i < n && Character.isWhitespace(inner.charAt(i))) i++;
                if (i < n && (inner.charAt(i) == '"' || inner.charAt(i) == '\'')) {
                    char q = inner.charAt(i++);
                    int vs = i;
                    while (i < n && inner.charAt(i) != q) i++;
                    value = inner.substring(vs, i);
                    if (i < n) i++;
                } else {
                    int vs = i;
                    while (i < n && !Character.isWhitespace(inner.charAt(i))) i++;
                    value = inner.substring(vs, i);
                }
            }
            el.attrs.put(name, MusicHe.decode(value));
        }
        return el;
    }
}
