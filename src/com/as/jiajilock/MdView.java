package com.as.jiajilock;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 极简 Markdown 渲染器。
 *
 * 支持：
 *   # / ## / ### 标题
 *   段落、- 列表、1. 列表、> 引用、--- 分隔线
 *   ``` 代码块 ```（等宽 + 白框）
 *   | 表格 |（每行一条横向行，列宽等分）
 *   **粗体**、`行内代码`、[文字](链接)
 *   <details><summary>标题</summary> 内容 </details>   ← 折叠，点击展开
 *
 * 不支持：图片、嵌套列表、HTML 其它标签。够 README 用。
 */
public final class MdView {

    private static final int WHITE = Color.rgb(255, 255, 255);
    private static final int DIM = Color.rgb(142, 142, 152);
    private static final int GREEN = Color.rgb(100, 230, 150);
    private static final int CODE_BG = Color.rgb(22, 22, 24);

    private MdView() {
    }

    public static View build(Activity a, String md) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.BLACK);

        if (md == null) md = "";
        String[] lines = md.replace("\r\n", "\n").replace("\r", "\n").split("\n", -1);

        int i = 0;
        while (i < lines.length) {
            String ln = lines[i];
            String t = ln.trim();

            // 代码块
            if (t.startsWith("```")) {
                StringBuilder code = new StringBuilder();
                i++;
                while (i < lines.length && !lines[i].trim().startsWith("```")) {
                    code.append(lines[i]).append('\n');
                    i++;
                }
                i++; // 跳过结束 ```
                box.addView(codeBlock(a, code.toString().replaceAll("\n$", "")));
                continue;
            }

            // 折叠块
            if (t.startsWith("<details")) {
                String summary = "展开";
                // GitHub 常见写法是 <details><summary>x</summary> 挤在同一行
                if (t.contains("<summary")) {
                    summary = stripTags(t.substring(t.indexOf("<summary")));
                }
                StringBuilder inner = new StringBuilder();
                i++;
                while (i < lines.length && !lines[i].trim().startsWith("</details")) {
                    String x = lines[i];
                    String xt = x.trim();
                    if (xt.startsWith("<summary")) {
                        summary = stripTags(xt);
                    } else {
                        inner.append(x).append('\n');
                    }
                    i++;
                }
                i++;
                box.addView(fold(a, summary, inner.toString()));
                continue;
            }

            if (t.isEmpty()) {
                i++;
                continue;
            }

            if (t.equals("---") || t.equals("***")) {
                View hr = new View(a);
                LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 1));
                hp.topMargin = dp(a, 10);
                hp.bottomMargin = dp(a, 10);
                hr.setLayoutParams(hp);
                hr.setBackgroundColor(Color.rgb(48, 48, 52));
                box.addView(hr);
                i++;
                continue;
            }

            if (t.startsWith("#")) {
                int level = 0;
                while (level < t.length() && t.charAt(level) == '#') level++;
                String head = t.substring(level).trim();
                box.addView(heading(a, head, level));
                i++;
                continue;
            }

            if (t.startsWith(">")) {
                StringBuilder q = new StringBuilder();
                while (i < lines.length && lines[i].trim().startsWith(">")) {
                    q.append(lines[i].trim().substring(1).trim()).append('\n');
                    i++;
                }
                if (stripImages(q.toString()).trim().length() > 0) {
                    box.addView(quote(a, q.toString().trim()));
                }
                continue;
            }

            // 表格
            if (t.startsWith("|") && i + 1 < lines.length && lines[i + 1].trim().contains("---")) {
                List<String[]> rows = new ArrayList<String[]>();
                while (i < lines.length && lines[i].trim().startsWith("|")) {
                    String row = lines[i].trim();
                    if (!row.contains("---")) {
                        rows.add(splitRow(row));
                    }
                    i++;
                }
                box.addView(table(a, rows));
                continue;
            }

            // 列表 / 普通段落：连续非空行合并成一段
            if (t.startsWith("- ") || t.startsWith("* ") || t.startsWith("+ ")
                    || t.matches("^\\d+\\..*")) {
                while (i < lines.length) {
                    String x = lines[i].trim();
                    if (x.isEmpty()) break;
                    boolean bullet = x.startsWith("- ") || x.startsWith("* ") || x.startsWith("+ ");
                    boolean num = x.matches("^\\d+\\..*");
                    if (!bullet && !num) break;
                    String body = bullet ? x.substring(2) : x.replaceFirst("^\\d+\\.", "").trim();
                    String mark = bullet ? "· " : x.replaceFirst("^(\\d+)\\..*", "$1. ");
                    TextView tv = inline(a, mark + body, 12, WHITE);
                    tv.setPadding(dp(a, 6), dp(a, 2), 0, dp(a, 2));
                    box.addView(tv);
                    i++;
                }
                continue;
            }

            StringBuilder para = new StringBuilder();
            while (i < lines.length) {
                String x = lines[i].trim();
                if (x.isEmpty() || x.startsWith("#") || x.startsWith("```")
                        || x.startsWith("|") || x.startsWith(">") || x.startsWith("<details")
                        || x.equals("---") || x.startsWith("- ") || x.startsWith("* ")
                        || x.matches("^\\d+\\..*")) {
                    break;
                }
                if (para.length() > 0) para.append('\n');
                para.append(x);
                i++;
            }
            // 只有图片（README 顶部的 badge）去掉后可能剩空段落，别留白块
            if (para.length() > 0 && stripImages(para.toString()).trim().length() > 0) {
                TextView tv = inline(a, para.toString(), 12, WHITE);
                tv.setPadding(0, dp(a, 3), 0, dp(a, 3));
                tv.setLineSpacing(dp(a, 3), 1f);
                box.addView(tv);
            } else {
                i++;
            }
        }
        return box;
    }

    // ---------------- 块级 ----------------

    private static View heading(Activity a, String text, int level) {
        int size = level == 1 ? 16 : (level == 2 ? 14 : 13);
        TextView tv = inline(a, text, size, WHITE);
        tv.setTypeface(Typeface.create("mono", Typeface.BOLD));
        tv.setPadding(0, level == 1 ? dp(a, 12) : dp(a, 8), 0, dp(a, 4));
        return tv;
    }

    private static View codeBlock(Activity a, String code) {
        TextView tv = new TextView(a);
        tv.setText(code);
        tv.setTextSize(11);
        tv.setTextColor(Color.rgb(210, 210, 215));
        tv.setTypeface(Typeface.create("mono", Typeface.NORMAL));
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(a, 10), dp(a, 9), dp(a, 10), dp(a, 9));
        tv.setBackgroundResource(R.drawable.panel_frame);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(a, 6);
        lp.bottomMargin = dp(a, 6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private static View quote(Activity a, String text) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(a, 4);
        lp.bottomMargin = dp(a, 4);
        row.setLayoutParams(lp);

        View bar = new View(a);
        bar.setBackgroundColor(Color.rgb(70, 70, 76));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(dp(a, 2),
                ViewGroup.LayoutParams.MATCH_PARENT);
        bar.setLayoutParams(bl);
        row.addView(bar);

        TextView tv = inline(a, text, 12, DIM);
        tv.setPadding(dp(a, 9), 0, 0, 0);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(tv);
        return row;
    }

    private static View table(Activity a, List<String[]> rows) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(a, 6);
        lp.bottomMargin = dp(a, 6);
        box.setLayoutParams(lp);
        box.setBackgroundResource(R.drawable.panel_frame);

        // 列宽按内容长度分配（中文按 2 计），否则等分会把长文本挤成竖排
        int cols = 0;
        for (String[] rr : rows) cols = Math.max(cols, rr.length);
        float[] wgt = new float[cols];
        for (String[] rr : rows) {
            for (int c = 0; c < rr.length && c < cols; c++) {
                wgt[c] = Math.max(wgt[c], width(rr[c]));
            }
        }
        for (int c = 0; c < cols; c++) {
            if (wgt[c] < 2f) wgt[c] = 2f;
        }

        for (int r = 0; r < rows.size(); r++) {
            String[] cells = rows.get(r);
            LinearLayout line = new LinearLayout(a);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setPadding(dp(a, 6), dp(a, 5), dp(a, 6), dp(a, 5));
            for (int c = 0; c < cells.length; c++) {
                TextView cell = inline(a, cells[c], 11, r == 0 ? GREEN : WHITE);
                if (r == 0) cell.setTypeface(Typeface.create("mono", Typeface.BOLD));
                cell.setLayoutParams(new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        c < cols ? wgt[c] : 1f));
                line.addView(cell);
            }
            box.addView(line);
            if (r == 0 && rows.size() > 1) {
                View hr = new View(a);
                hr.setBackgroundColor(Color.rgb(48, 48, 52));
                hr.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 1)));
                box.addView(hr);
            }
        }
        return box;
    }

    /** <details>：默认收起，点标题展开 */
    private static View fold(Activity a, String summary, String inner) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(a, 4);
        lp.bottomMargin = dp(a, 4);
        box.setLayoutParams(lp);
        box.setBackgroundResource(R.drawable.panel_frame);

        final TextView head = new TextView(a);
        head.setText("▸ " + summary);
        head.setTextSize(12);
        head.setTextColor(WHITE);
        head.setPadding(dp(a, 10), dp(a, 8), dp(a, 10), dp(a, 8));
        box.addView(head);

        final View content = build(a, inner);
        content.setVisibility(View.GONE);
        content.setPadding(dp(a, 10), 0, dp(a, 6), dp(a, 8));
        box.addView(content);

        head.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean open = content.getVisibility() == View.VISIBLE;
                content.setVisibility(open ? View.GONE : View.VISIBLE);
                head.setText((open ? "▸ " : "▾ ") + head.getText().toString().substring(2));
            }
        });
        return box;
    }

    // ---------------- 行内 ----------------

    /** README 顶部的 ![版本](badge) 这类图片：整段去掉，不然会渲染成 “!版本” */
    private static String stripImages(String s) {
        if (s == null || s.indexOf("![") < 0) return s;
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < s.length()) {
            int p = s.indexOf("![", i);
            if (p < 0) {
                out.append(s.substring(i));
                break;
            }
            int close = s.indexOf(']', p + 2);
            int pare = (close < 0) ? -1 : s.indexOf('(', close);
            if (close < 0 || pare != close + 1) {
                out.append(s.substring(i, p + 2));
                i = p + 2;
                continue;
            }
            int end = s.indexOf(')', pare + 1);
            if (end < 0) {
                out.append(s.substring(i, p + 2));
                i = p + 2;
                continue;
            }
            out.append(s.substring(i, p));
            i = end + 1;
        }
        return out.toString();
    }

    static TextView inline(final Activity a, String raw, int size, int color) {
        TextView tv = new TextView(a);
        tv.setTextSize(size);
        tv.setTextColor(color);
        String text = raw == null ? "" : stripImages(raw);

        SpannableStringBuilder sb = new SpannableStringBuilder();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);

            // **粗体**
            if (c == '*' && i + 1 < text.length() && text.charAt(i + 1) == '*') {
                int end = text.indexOf("**", i + 2);
                if (end > 0) {
                    int s = sb.length();
                    sb.append(text.substring(i + 2, end));
                    sb.setSpan(new StyleSpan(Typeface.BOLD), s, sb.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = end + 2;
                    continue;
                }
            }

            // *斜体*（README 里 *moderate*：这种写法，不认就会留着星号）
            if (c == '*' && (i + 1 >= text.length() || text.charAt(i + 1) != '*')) {
                int end = text.indexOf('*', i + 1);
                if (end > 0 && (end + 1 >= text.length() || text.charAt(end + 1) != '*')) {
                    int st = sb.length();
                    sb.append(text.substring(i + 1, end));
                    sb.setSpan(new StyleSpan(Typeface.ITALIC), st, sb.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = end + 1;
                    continue;
                }
            }

            // `代码`
            if (c == '`') {
                int end = text.indexOf('`', i + 1);
                if (end > 0) {
                    int s = sb.length();
                    sb.append(text.substring(i + 1, end));
                    sb.setSpan(new android.text.style.TypefaceSpan("monospace"), s, sb.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new ForegroundColorSpan(GREEN), s, sb.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = end + 1;
                    continue;
                }
            }

            // [文字](链接)
            if (c == '[') {
                int close = text.indexOf(']', i);
                if (close > 0 && close + 1 < text.length() && text.charAt(close + 1) == '(') {
                    int end = text.indexOf(')', close + 2);
                    if (end > 0) {
                        final String label = text.substring(i + 1, close);
                        final String url = text.substring(close + 2, end);
                        int s = sb.length();
                        sb.append(label);
                        sb.setSpan(new ClickableSpan() {
                            @Override
                            public void onClick(View w) {
                                try {
                                    w.getContext().startActivity(
                                            new android.content.Intent(
                                                    android.content.Intent.ACTION_VIEW,
                                                    android.net.Uri.parse(url)));
                                } catch (Throwable ignored) {
                                }
                            }

                            @Override
                            public void updateDrawState(TextPaint ds) {
                                ds.setColor(GREEN);
                                ds.setUnderlineText(false);
                            }
                        }, s, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        i = end + 1;
                        continue;
                    }
                }
            }

            sb.append(c);
            i++;
        }
        tv.setText(sb);
        tv.setMovementMethod(LinkMovementMethod.getInstance());
        tv.setHighlightColor(Color.TRANSPARENT);
        return tv;
    }

    // ---------------- 工具 ----------------

    private static String[] splitRow(String row) {
        String s = row.trim();
        if (s.startsWith("|")) s = s.substring(1);
        if (s.endsWith("|")) s = s.substring(0, s.length() - 1);
        String[] parts = s.split("\\|");
        for (int i = 0; i < parts.length; i++) parts[i] = parts[i].trim();
        return parts;
    }

    /** 估算显示宽度：中文/全角算 2，其它算 1 */
    private static float width(String s) {
        if (s == null) return 1f;
        float w = 0f;
        for (int i = 0; i < s.length(); i++) {
            w += (s.charAt(i) > 0x2E80) ? 2f : 1f;
        }
        return Math.max(1f, w);
    }

    private static String stripTags(String s) {
        return s.replaceAll("<[^>]+>", "").trim();
    }

    static int dp(Activity a, int v) {
        return Math.round(a.getResources().getDisplayMetrics().density * v);
    }
}