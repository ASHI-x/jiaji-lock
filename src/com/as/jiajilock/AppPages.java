package com.as.jiajilock;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 白名单页 / 锁应用(suspend)页 */
public class AppPages {

    private static void tip(LinearLayout root, Activity a, String s) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(13);
        t.setTextColor(Color.GRAY);
        t.setPadding(0, 0, 0, 16);
        root.addView(t);
    }

/** 白名单页：强制白名单 + 自定义白名单（都可折叠；右上 + 打开选择面板） */
    public static View whitelist(final Activity a) {
        ScrollView scroll = new ScrollView(a);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(a, 12), dp(a, 8), dp(a, 12), dp(a, 64));

        final Set<String> wl = AppRepo.getWhitelist(a);
        final Set<String> imes = AppRepo.enabledImePkgs(a);

        final LinearLayout b1 = new LinearLayout(a);
        b1.setOrientation(LinearLayout.VERTICAL);
        java.util.LinkedHashSet<String> forcedAll = new java.util.LinkedHashSet<String>();
        for (String p : AppRepo.FORCED) forcedAll.add(p);
        forcedAll.addAll(imes);                       // 已启用的输入法
        for (String p : AppRepo.IME_PKGS) {           // 主流输入法（只在装了的时候列出来）
            try {
                a.getPackageManager().getApplicationInfo(p, 0);
                forcedAll.add(p);
            } catch (Throwable ignored) {
            }
        }
        for (String p : forcedAll) b1.addView(entry(a, p, imes, true));
        root.addView(groupHead(a, "-强制白名单", b1, null,
                "预设的白名单，不可修改，已包含部分重要应用：常见输入法、部分系统应用"));
        root.addView(b1);

        final LinearLayout b2 = new LinearLayout(a);
        b2.setOrientation(LinearLayout.VERTICAL);
        fillCustom(a, b2, wl, imes);
        root.addView(groupHead(a, "-自定义白名单", b2, new Runnable() {
            @Override
            public void run() {
                picker(a, wl, new Runnable() {
                    @Override
                    public void run() {
                        fillCustom(a, b2, wl, AppRepo.enabledImePkgs(a));
                    }
                });
            }
        }, "可修改的白名单。绿色 = 已添加应用 / 蓝色 = 疑似系统应用或输入法 / 白色 = 普通应用"));
        root.addView(b2);

        scroll.addView(root);
        return scroll;
    }

    interface HoursCb {
        void on(int hours);
    }

    /** 弹“锁多少小时”输入框（默认 24） */
    /** 弹“锁多少小时”（黑底白框，和 App 其它弹窗一致） */
    /** 锁定时长：滑条 1~168 小时（黑底白框，和 App 其它弹窗一致） */
    static void askHours(final Activity a, String title, int def, final HoursCb cb) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.dlg_frame);
        int pad = dp(a, 16);
        box.setPadding(pad, dp(a, 12), pad, dp(a, 12));

        TextView t = new TextView(a);
        t.setText(title);
        t.setTextSize(14);
        t.setTextColor(Color.WHITE);
        box.addView(t);

        View ln = new View(a);
        ln.setBackgroundColor(Color.WHITE);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1);
        llp.topMargin = dp(a, 8);
        box.addView(ln, llp);

        TextView msg = new TextView(a);
        msg.setText("锁定后倒计时结束前无法直接更改，但机仍可修改");
        msg.setTextSize(12.5f);
        msg.setTextColor(Color.rgb(200, 200, 212));
        msg.setPadding(0, dp(a, 10), 0, dp(a, 10));
        box.addView(msg);

        final TextView val = new TextView(a);
        int init = def < 1 ? 1 : (def > 168 ? 168 : def);
        val.setText(init + " 小时");
        val.setTextSize(20);
        val.setTextColor(Color.rgb(100, 230, 150));
        val.setGravity(android.view.Gravity.CENTER);
        box.addView(val);

        final Slider sb = new Slider(a);
        sb.setMax(168);           // 1..168
        sb.setProgress(init);
        sb.setOnChange(new Slider.OnChange() {
            @Override
            public void on(int v) {
                val.setText(v + " 小时");
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 40));
        slp.topMargin = dp(a, 2);
        box.addView(sb, slp);

        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.END);
        row.setPadding(0, dp(a, 14), 0, 0);
        row.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));

        final android.app.AlertDialog d = new android.app.AlertDialog.Builder(a)
                .setView(box).create();
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        }

        TextView cancel = new TextView(a);
        cancel.setText("取消");
        cancel.setTextSize(13);
        cancel.setTextColor(Color.WHITE);
        cancel.setBackgroundResource(R.drawable.dlg_ok);
        cancel.setPadding(dp(a, 20), dp(a, 6), dp(a, 20), dp(a, 6));
        row.addView(cancel);
        LinearLayout.LayoutParams clp = (LinearLayout.LayoutParams) cancel.getLayoutParams();
        clp.rightMargin = dp(a, 10);

        TextView ok = new TextView(a);
        ok.setText("锁定");
        ok.setTextSize(13);
        ok.setTextColor(Color.WHITE);
        ok.setBackgroundResource(R.drawable.dlg_ok);
        ok.setPadding(dp(a, 22), dp(a, 6), dp(a, 22), dp(a, 6));
        row.addView(ok);
        box.addView(row);

        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
                int hh = sb.getProgress();
                if (hh < 1) hh = 1;
                if (hh > 168) hh = 168;
                cb.on(hh);
            }
        });
        d.show();
    }

    /** 点锁图标：看下一次解锁时间 */
    static void showLockInfo(final Activity a, String pkg) {
        long until = AppRepo.limitLockUntil(a, pkg);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.dlg_frame);
        int pad = dp(a, 16);
        box.setPadding(pad, dp(a, 12), pad, dp(a, 12));

        TextView t = new TextView(a);
        t.setText(labelOf(a, pkg) + " 的额度");
        t.setTextSize(14);
        t.setTextColor(Color.WHITE);
        box.addView(t);

        View ln = new View(a);
        ln.setBackgroundColor(Color.WHITE);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1);
        llp.topMargin = dp(a, 8);
        box.addView(ln, llp);

        TextView b = new TextView(a);
        b.setText("下一次解锁：" + fmtUntil(until)
                + "\n锁定期间：界面改不动，机仍可修改");
        b.setTextSize(13);
        b.setTextColor(Color.rgb(220, 220, 230));
        b.setLineSpacing(dp(a, 4), 1f);
        b.setPadding(0, dp(a, 10), 0, dp(a, 6));
        box.addView(b);

        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.END);
        row.setPadding(0, dp(a, 12), 0, 0);
        row.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView ok = new TextView(a);
        ok.setText("知道了");
        ok.setTextSize(13);
        ok.setTextColor(Color.WHITE);
        ok.setBackgroundResource(R.drawable.dlg_ok);
        ok.setPadding(dp(a, 22), dp(a, 6), dp(a, 22), dp(a, 6));
        row.addView(ok);
        box.addView(row);

        final android.app.AlertDialog d = new android.app.AlertDialog.Builder(a)
                .setView(box).create();
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        }
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        d.show();
    }


    static String fmtShort(long until) {
        java.util.Calendar c1 = java.util.Calendar.getInstance();
        java.util.Calendar c2 = java.util.Calendar.getInstance();
        c1.setTimeInMillis(System.currentTimeMillis());
        c2.setTimeInMillis(until);
        boolean sameDay = c1.get(java.util.Calendar.DAY_OF_YEAR)
                == c2.get(java.util.Calendar.DAY_OF_YEAR)
                && c1.get(java.util.Calendar.YEAR) == c2.get(java.util.Calendar.YEAR);
        return new java.text.SimpleDateFormat(sameDay ? "HH:mm" : "MM-dd HH:mm",
                java.util.Locale.US).format(new java.util.Date(until));
    }

    static String fmtUntil(long until) {
        return new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US)
                .format(new java.util.Date(until));
    }

    private static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 折叠组的头（onPlus 非空时右侧有 + 按钮） */
    private static View groupHead(final Activity a, final String name, final View body,
                                  final Runnable onPlus) {
        return groupHead(a, name, body, onPlus, null);
    }

    private static View groupHead(final Activity a, final String name, final View body,
                                  final Runnable onPlus, String help) {
        body.setVisibility(View.GONE);          // 默认全部收起
        LinearLayout h = new LinearLayout(a);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(android.view.Gravity.CENTER_VERTICAL);
        final TextView t = new TextView(a);
        t.setText(name + "  ∨");
        t.setTextSize(14);
        t.setTextColor(Color.WHITE);
        t.setPadding(dp(a, 2), dp(a, 12), dp(a, 2), dp(a, 12));
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean show = body.getVisibility() != View.VISIBLE;
                body.setVisibility(show ? View.VISIBLE : View.GONE);
                t.setText(name + (show ? "  ∧" : "  ∨"));
            }
        });
        if (help == null) {
            h.addView(t, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        } else {
            h.addView(t, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            h.addView(qm(a, help));
            h.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
        }
        if (onPlus != null) {
            TextView plus = new TextView(a);
            plus.setText("+");
            plus.setTextSize(22);
            plus.setGravity(android.view.Gravity.CENTER);
            plus.setTextColor(Color.WHITE);
            plus.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    onPlus.run();
                }
            });
            h.addView(plus, new LinearLayout.LayoutParams(dp(a, 40), dp(a, 36)));
        }
        return h;
    }

    private static boolean isSystem(Activity a, String pkg) {
        try {
            android.content.pm.ApplicationInfo ai =
                    a.getPackageManager().getApplicationInfo(pkg, 0);
            return (ai.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 一行：·名字 + 包名（输入法/系统应用用蓝字） */
    private static View entry(Activity a, String pkg, Set<String> imes, boolean locked) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(a, 8), dp(a, 3), dp(a, 4), dp(a, 3));
        boolean blue = imes.contains(pkg) || AppRepo.looksLikeIme(pkg) || isSystem(a, pkg);
        TextView t1 = new TextView(a);
        t1.setText("· " + labelOf(a, pkg));
        t1.setTextSize(13);
        // 强制项：黄字、不带任何附加字
        t1.setTextColor(locked ? Color.rgb(255, 216, 77)
                : (blue ? Color.rgb(90, 170, 255) : Color.WHITE));
        TextView t2 = new TextView(a);
        t2.setText("  " + pkg);
        t2.setTextSize(11);
        t2.setTextColor(locked ? Color.rgb(255, 216, 77)
                : (blue ? Color.rgb(90, 170, 255) : Color.rgb(150, 150, 160)));
        row.addView(t1);
        row.addView(t2);
        return row;
    }

    /** 自定义白名单的内容（可随时重建） */
    private static void fillCustom(final Activity a, final LinearLayout box,
                                   final Set<String> wl, Set<String> imes) {
        box.removeAllViews();
        List<String> list = new ArrayList<String>();
        for (String p : wl) {
            if (!AppRepo.isForced(a, p)) list.add(p);
        }
        if (list.isEmpty()) {
            TextView t = new TextView(a);
            t.setText("· （还没添加，点右上角 +）");
            t.setTextSize(12);
            t.setTextColor(Color.rgb(150, 150, 160));
            t.setPadding(dp(a, 8), dp(a, 4), 0, dp(a, 8));
            box.addView(t);
            return;
        }
        for (final String p : list) {
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.addView(entry(a, p, imes, false), new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView del = new TextView(a);
            del.setText("×");
            del.setTextSize(16);
            del.setTextColor(Color.rgb(215, 95, 95));
            del.setPadding(dp(a, 10), 0, dp(a, 10), 0);
            del.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Set<String> s = AppRepo.getWhitelist(a);
                    s.remove(p);
                    AppRepo.setWhitelist(a, s);
                    wl.remove(p);
                    fillCustom(a, box, wl, AppRepo.enabledImePkgs(a));
                }
            });
            row.addView(del);
            box.addView(row);
        }
    }

    /** 选择面板：搜索 + 勾选 + ✓（输入法/系统应用蓝字） */
    private static void picker(final Activity a, final Set<String> wl, final Runnable after) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(a, 12), dp(a, 12), dp(a, 12), dp(a, 12));

        LinearLayout top = new LinearLayout(a);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(android.view.Gravity.CENTER_VERTICAL);
        final android.widget.EditText search = new android.widget.EditText(a);
        search.setSingleLine();
        search.setHint("搜索");
        search.setTextSize(13);
        top.addView(search, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button ok = new Button(a);
        ok.setText("✓");
        ok.setTextSize(12);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(dp(a, 38), dp(a, 30));
        olp.leftMargin = dp(a, 6);
        top.addView(ok, olp);
        box.addView(top);

        final Set<String> imes = AppRepo.enabledImePkgs(a);
        List<AppRepo.Item> items = new ArrayList<AppRepo.Item>(AppRepo.launchable(a));
        Set<String> seen = new HashSet<String>();
        for (AppRepo.Item it : items) seen.add(it.pkg);
        for (String p : imes) {
            if (!seen.contains(p)) items.add(new AppRepo.Item(p, p, true));
        }

        final List<android.widget.CheckBox> cbs = new ArrayList<android.widget.CheckBox>();
        final List<String> keys = new ArrayList<String>();
        final List<String> texts = new ArrayList<String>();
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        for (AppRepo.Item it : items) {
            final android.widget.CheckBox cb = new android.widget.CheckBox(a);
            cb.setTextSize(12);
            cb.setText(it.label + "\n" + it.pkg);
            boolean forced = AppRepo.isForced(a, it.pkg);
            cb.setChecked(wl.contains(it.pkg) || forced);
            if (forced) cb.setEnabled(false);
            final boolean blue = imes.contains(it.pkg) || it.system || AppRepo.looksLikeIme(it.pkg);
            // 选中就变绿（一眼能看出选没选）
            cb.setTextColor(cb.isChecked() ? Color.rgb(100, 230, 150)
                    : (blue ? Color.rgb(90, 170, 255) : Color.rgb(232, 232, 238)));
            cb.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                    b.setTextColor(checked ? Color.rgb(100, 230, 150)
                            : (blue ? Color.rgb(90, 170, 255) : Color.rgb(232, 232, 238)));
                }
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = dp(a, 3);
            list.addView(cb, clp);
            cbs.add(cb);
            keys.add(it.pkg);
            texts.add((it.label + " " + it.pkg).toLowerCase());
        }

        FrameLayout fl = new FrameLayout(a);
        ScrollView sv = new ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        sv.setPadding(0, dp(a, 6), dp(a, 10), dp(a, 6));
        sv.addView(list, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        fl.addView(sv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        Glyphs.VScrollBar bar = new Glyphs.VScrollBar(a);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(a, 3),
                ViewGroup.LayoutParams.MATCH_PARENT);
        blp.gravity = android.view.Gravity.END | android.view.Gravity.TOP;
        blp.topMargin = dp(a, 6);
        blp.bottomMargin = dp(a, 6);
        blp.rightMargin = dp(a, 2);
        fl.addView(bar, blp);
        bar.bind(sv);
        box.addView(fl, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 380)));

        final android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(a)
                .setView(box).create();

        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int st, int c, int af) {
            }

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c) {
            }

            @Override
            public void afterTextChanged(android.text.Editable e) {
                String q = e.toString().trim().toLowerCase();
                for (int i = 0; i < cbs.size(); i++) {
                    boolean show = q.isEmpty() || texts.get(i).contains(q);
                    cbs.get(i).setVisibility(show ? View.VISIBLE : View.GONE);
                }
            }
        });

        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Set<String> s = AppRepo.getWhitelist(a);
                for (int i = 0; i < cbs.size(); i++) {
                    if (!cbs.get(i).isEnabled()) continue;
                    if (cbs.get(i).isChecked()) s.add(keys.get(i));
                    else s.remove(keys.get(i));
                }
                AppRepo.setWhitelist(a, s);
                wl.clear();
                wl.addAll(s);
                dlg.dismiss();
                if (after != null) after.run();
            }
        });

        dlg.show();
    }
    public static View suspendPage(final Activity a) {
        final Context ctx = a;
        ScrollView scroll = new ScrollView(a);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 24, 32, 64);

        tip(root, a, "勾选要冻结的应用 → 点「锁定」。冻结后点开就闪退/起不来（系统级，杀进程也没用）。\n白名单应用免疫，不可选。");

        final Set<String> sus = AppRepo.getAllSuspended(a);
        final List<CheckBox> boxes = new ArrayList<CheckBox>();
        final List<String> pkgs = new ArrayList<String>();

        for (AppRepo.Item it : AppRepo.launchable(a)) {
            if (it.system && !AppRepo.isForced(a, it.pkg)) continue;   // 只锁第三方
            boolean immune = AppRepo.isWhitelisted(a, it.pkg);
            CheckBox cb = new CheckBox(a);
            cb.setTextSize(13);
            cb.setChecked(!immune && sus.contains(it.pkg));
            if (immune) cb.setEnabled(false);
            cb.setText(it.label + (immune ? "  [白名单·免疫]" : "") + "\n" + it.pkg);
            root.addView(cb, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            boxes.add(cb);
            pkgs.add(it.pkg);
        }

        LinearLayout btns = new LinearLayout(a);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        Button lock = new Button(a);
        lock.setText("锁定（suspend）");
        lock.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                applySuspend(a, boxes, pkgs);
            }
        });
        Button unlock = new Button(a);
        unlock.setText("全部解除");
        unlock.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                for (CheckBox cb : boxes) cb.setChecked(false);
                applySuspend(a, boxes, pkgs);
            }
        });
        btns.addView(lock, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f));
        btns.addView(unlock, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(btns);

        Button refresh = new Button(a);
        refresh.setText("刷新系统冻结状态（含非本 App 冻结的）");
        refresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Toast.makeText(ctx, "扫描中…", Toast.LENGTH_SHORT).show();
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final Set<String> sys = AppRepo.scanSuspended();
                        a.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                int n = 0;
                                for (int i = 0; i < pkgs.size(); i++) {
                                    if (sys.contains(pkgs.get(i)) && boxes.get(i).isEnabled()
                                            && !boxes.get(i).isChecked()) {
                                        boxes.get(i).setChecked(true);
                                        n++;
                                    }
                                }
                                Toast.makeText(ctx, "系统里共 " + sys.size()
                                        + " 个被冻结，本次勾上 " + n + " 个", Toast.LENGTH_LONG).show();
                            }
                        });
                    }
                }).start();
            }
        });
        root.addView(refresh);

        // 打开页面时静默扫一次，让"勾选状态 = 系统真实状态"，避免误伤
        new Thread(new Runnable() {
            @Override
            public void run() {
                final Set<String> sys = AppRepo.scanSuspended();
                if (sys.isEmpty()) return;
                a.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        for (int i = 0; i < pkgs.size(); i++) {
                            if (sys.contains(pkgs.get(i)) && boxes.get(i).isEnabled()) {
                                boxes.get(i).setChecked(true);
                            }
                        }
                    }
                });
            }
        }).start();

        TextView hint = new TextView(a);
        hint.setTextSize(12);
        hint.setTextColor(Color.GRAY);
        hint.setPadding(0, 12, 0, 0);
        hint.setText("当前已冻结（来自本机记录）：" + AppRepo.getSuspended(a).size() + " 个");
        root.addView(hint);

        scroll.addView(root);
        return scroll;
    }

    /** 按勾选状态实际执行 suspend / unsuspend（后台线程，避免卡UI） */
    private static void applySuspend(final Activity a,
                                     final List<CheckBox> boxes,
                                     final List<String> pkgs) {
        final Set<String> target = new HashSet<String>();
        for (int i = 0; i < boxes.size(); i++) {
            if (boxes.get(i).isChecked() && boxes.get(i).isEnabled()) target.add(pkgs.get(i));
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                // 把"系统里已存在的冻结"也算进来，否则解不掉不是本 App 冻的
                Set<String> old = new HashSet<String>(AppRepo.getAllSuspended(a));
                old.addAll(AppRepo.scanSuspended());
                final StringBuilder log = new StringBuilder();
                int done = 0;
                for (String p : target) {
                    if (AppRepo.isWhitelisted(a, p)) continue;   // 白名单：绝对免疫（双保险）
                    if (!old.contains(p)) {
                        String r = AppRepo.suspend(p);
                        AppRepo.markLocked(a, p);      // 记下锁定时间
                        AppRepo.addLog(a, "冻结 " + p + "（手动）");
                        log.append("冻结 ").append(p).append(r.isEmpty() ? " ok" : (" -> " + r)).append('\n');
                    }
                    done++;
                }
                Set<String> released = AppRepo.getReleased(a);
                for (String p : old) {
                    if (!target.contains(p)) {
                        String r = AppRepo.unsuspend(p);
                        released.add(p);
                        AppRepo.addLog(a, "解除 " + p);
                        log.append("解除 ").append(p).append(r.isEmpty() ? " ok" : (" -> " + r)).append('\n');
                    }
                }
                for (String p : target) released.remove(p);
                AppRepo.setReleased(a, released);
                Set<String> auto = AppRepo.getAutoSus(a);
                auto.retainAll(target);
                AppRepo.setAutoSus(a, auto);
                AppRepo.setSuspended(a, new HashSet<String>(target));
                final String msg = "已冻结 " + target.size() + " 个"
                        + (log.length() > 0 ? ("\n" + log.toString().trim()) : "");
                a.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        Toast.makeText(a, msg.length() > 400 ? msg.substring(0, 400) : msg,
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
        }).start();
    }

    /** 每日使用上限页：勾选 + 填分钟 */
/** 额度页（和白名单同一套交互）：先 + 添加应用，再设 上限分钟 / 提醒% */
    public static View limitsPage(final Activity a) {
        ScrollView scroll = new ScrollView(a);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(a, 12), dp(a, 8), dp(a, 12), dp(a, 64));

        final LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);

        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView lockAll = new TextView(a);
        lockAll.setText("锁全部");
        lockAll.setTextSize(12);
        lockAll.setTextColor(Color.rgb(205, 205, 215));
        lockAll.setPadding(dp(a, 10), 0, dp(a, 10), 0);
        lockAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int todo = 0;
                for (String[] r : AppRepo.limitedApps(a)) {
                    if (AppRepo.isWhitelisted(a, r[0])) continue;
                    if (AppRepo.limitLocked(a, r[0])) continue;
                    todo++;
                }
                if (todo == 0) {
                    Toast.makeText(a, "没有可锁的额度", Toast.LENGTH_SHORT).show();
                    return;
                }
                askHours(a, "锁定全部额度（" + todo + " 个）", 24, new HoursCb() {
                    @Override
                    public void on(int hours) {
                        long until = System.currentTimeMillis() + (long) hours * 3600000L;
                        int c2 = 0;
                        for (String[] r : AppRepo.limitedApps(a)) {
                            if (AppRepo.isWhitelisted(a, r[0])) continue;
                            AppRepo.setLimitLockUntil(a, r[0], until);
                            c2++;
                        }
                        fillLimits(a, list);
                        Toast.makeText(a, "已锁 " + c2 + " 个 · 至 " + fmtUntil(until),
                                Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
        TextView ht2 = new TextView(a);
        ht2.setText("-已设应用额度");
        ht2.setTextSize(14);
        ht2.setTextColor(Color.WHITE);
        ht2.setPadding(dp(a, 2), dp(a, 10), dp(a, 2), dp(a, 10));
        head.addView(ht2, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        head.addView(qm(a, "为你的应用添加每日使用上限（24 时重置）\n"
                + "额度 = 1-1200min / 提醒百分比 = 1-99%\n"
                + "百分比提醒需前往 [通知] 开启"));
        head.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView plus = new TextView(a);
        plus.setText("+");
        plus.setTextSize(22);
        plus.setGravity(android.view.Gravity.CENTER);
        plus.setTextColor(Color.WHITE);
        plus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                limitPicker(a, new Runnable() {
                    @Override
                    public void run() {
                        fillLimits(a, list);
                    }
                });
            }
        });
        // 「锁全部」放最右、紧挨着「+」：它是批量操作，贴着列表操作区更顺手
        LinearLayout.LayoutParams lalp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lalp.rightMargin = dp(a, 2);
        head.addView(lockAll, lalp);
        head.addView(plus, new LinearLayout.LayoutParams(dp(a, 40), dp(a, 36)));
        root.addView(head);
        root.addView(line(a));

        fillLimits(a, list);
        root.addView(list);

        Button save = new Button(a);
        save.setText("保存额度");
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int n = 0;
                int lockedN = 0;
                int freeN = 0;
                for (int i = 0; i < list.getChildCount(); i++) {
                    Object[] tag = (Object[]) list.getChildAt(i).getTag();
                    if (tag == null) continue;
                    String pkg = (String) tag[0];
                    android.widget.EditText em = (android.widget.EditText) tag[1];
                    android.widget.EditText ep = (android.widget.EditText) tag[2];
                    int m = 0;
                    try {
                        m = Integer.parseInt(em.getText().toString().trim());
                    } catch (Throwable t) {
                        m = 0;
                    }
                    if (m < 0) m = 0;
                    if (m > 24 * 60) m = 24 * 60;
                    int pv = 0;
                    try {
                        pv = Integer.parseInt(ep.getText().toString().trim());
                    } catch (Throwable t) {
                        pv = 0;
                    }
                    if (pv < 0) pv = 0;
                    if (AppRepo.limitLocked(a, pkg)) {
                        // 额度今天已锁：上限不动，提醒%照旧能改
                        AppRepo.setPct(a, pkg, pv);
                        lockedN++;
                        continue;
                    }
                    int oldLim = AppRepo.getLimit(a, pkg);
                    AppRepo.setLimit(a, pkg, m);
                    AppRepo.setPct(a, pkg, pv);
                    if (m > 0) n++;
                    // 只对"这一行真的被调高了"的应用解冻。
                    // （以前对每一行都试，导致保存一次就把一大堆应用刷成"已解冻"）
                    if (m > oldLim && AppRepo.releaseIfUnderLimit(a, pkg)) freeN++;
                }
                Toast.makeText(a, "已保存 " + n + " 个应用的额度"
                                + (lockedN > 0 ? "（" + lockedN + " 个额度已锁，只改了提醒%）" : "")
                                + (freeN > 0 ? "（" + freeN + " 个已自动解冻）" : ""),
                        Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                dp(a, 130), ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(a, 12);
        root.addView(save, slp);

        // 额度用完时的行为：冻结 / 只提醒
        LinearLayout fzRow = new LinearLayout(a);
        fzRow.setOrientation(LinearLayout.HORIZONTAL);
        fzRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        fzRow.setPadding(0, dp(a, 14), 0, 0);
        TextView fzT = new TextView(a);
        fzT.setText("真冻结");
        fzT.setTextSize(13);
        fzT.setTextColor(Color.WHITE);
        fzRow.addView(fzT);
        Glyphs.Badge fzQ = new Glyphs.Badge(a, Color.rgb(228, 228, 236));
        fzQ.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    ((ConsoleUI.Host) a).showHelp("真冻结",
                            "开启时：\n设置了额度且达到上限 = 冻结该应用\n\n"
                                    + "关闭时：\n设置了额度但不会冻结，只作提醒\n\n"
                                    + "注意：\n一旦锁定了额度，不论是否开启该项，"
                                    + "达到上限都会冻结该应用");
                } catch (Throwable ignored) {
                }
            }
        });
        LinearLayout.LayoutParams fqlp = new LinearLayout.LayoutParams(dp(a, 13), dp(a, 13));
        fqlp.leftMargin = dp(a, 7);
        fzRow.addView(fzQ, fqlp);
        fzRow.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
        final Glyphs.Toggle tgFz = new Glyphs.Toggle(a, AppRepo.flag(a, "limit_freeze", true));
        tgFz.setOnChange(new Glyphs.Toggle.OnChange() {
            @Override
            public void onChanged(boolean v) {
                AppRepo.setFlag(a, "limit_freeze", v);
                Toast.makeText(a, v ? "用完就冻结" : "只提醒，不冻结",
                        Toast.LENGTH_SHORT).show();
            }
        });
        fzRow.addView(tgFz, new LinearLayout.LayoutParams(dp(a, 42), dp(a, 21)));
        root.addView(fzRow);
        TextView fzHint = new TextView(a);
        fzHint.setTextSize(11);
        fzHint.setTextColor(Color.rgb(150, 150, 160));
        fzHint.setPadding(dp(a, 2), dp(a, 6), 0, 0);
        fzHint.setText("调高上限后，如果新的上限已经大于今天已用，会自动解冻。\n"
                + "被直接冻结的应用不受额度更改影响（24 点自动解冻，或手动解冻）。");
        root.addView(fzHint);


        // 仅屏障模式：应用额度不生效 → 整页变灰不可用
        if ("barrier".equals(AppRepo.getRunMode(a))) {
            // 仅屏障模式：整页变灰（提示统一挪到标题右边的模式角标里）
            grayAll(root);
        }
        scroll.addView(root);
        return scroll;
    }

    /** 说明里的跳转 */
    private static CharSequence linkify(final Activity a, String s) {
        android.text.SpannableString sp = new android.text.SpannableString(s);
        String[] all = {"[关于]", "[指南]", "[通知]"};
        for (int li = 0; li < all.length; li++) {
            final String lb = all[li];
            int i = 0;
            while (true) {
                int p = s.indexOf(lb, i);
                if (p < 0) break;
                final int en = p + lb.length();
                sp.setSpan(new android.text.style.ClickableSpan() {
                    @Override
                    public void onClick(View w) {
                        try {
                            if (a instanceof MainActivity) ((MainActivity) a).gotoHelp(lb);
                        } catch (Throwable ignored) {
                        }
                    }

                    @Override
                    public void updateDrawState(android.text.TextPaint tp) {
                        tp.setColor(Color.rgb(100, 230, 150));
                        tp.setUnderlineText(true);
                    }
                }, p, en, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                i = en;
            }
        }
        return sp;
    }

    /** 说明弹窗 */
    static void info(final Activity a, String text) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.dlg_frame);
        int p = dp(a, 16);
        box.setPadding(p, dp(a, 12), p, dp(a, 12));
        TextView t = new TextView(a);
        t.setText("说明");
        t.setTextSize(14);
        t.setTextColor(Color.WHITE);
        box.addView(t);
        box.addView(line(a));
        TextView b = new TextView(a);
        b.setText(linkify(a, text));
        b.setTextSize(13);
        b.setTextColor(Color.rgb(220, 220, 230));
        b.setLineSpacing(dp(a, 4), 1f);
        b.setPadding(0, dp(a, 12), 0, dp(a, 4));
        b.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        b.setHighlightColor(Color.TRANSPARENT);
        box.addView(b);
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.END);
        row.setPadding(0, dp(a, 14), 0, 0);
        TextView ok = new TextView(a);
        ok.setText("OK");
        ok.setTextSize(13);
        ok.setTextColor(Color.WHITE);
        ok.setBackgroundResource(R.drawable.dlg_ok);
        ok.setPadding(dp(a, 22), dp(a, 6), dp(a, 22), dp(a, 6));
        row.addView(ok);
        box.addView(row);
        final android.app.AlertDialog d = new android.app.AlertDialog.Builder(a)
                .setView(box).create();
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        }
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        d.show();
    }

    /** 小问号 */
    static View qm(final Activity a, final String text) {
        LinearLayout wrap = new LinearLayout(a);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setGravity(android.view.Gravity.CENTER_VERTICAL);
        Glyphs.Badge b = new Glyphs.Badge(a, Color.rgb(228, 228, 236));
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                info(a, text);
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(a, 13), dp(a, 13));
        lp.leftMargin = dp(a, 5);
        wrap.addView(b, lp);
        return wrap;
    }

    /** 二次确认弹窗（白框黑底，和别处一套样式） */
    private static void confirm(final Activity a, String title, String body, String okText,
                                final Runnable onOk) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.dlg_frame);
        int p = dp(a, 16);
        box.setPadding(p, dp(a, 12), p, dp(a, 12));
        TextView t = new TextView(a);
        t.setText(title);
        t.setTextSize(14);
        t.setTextColor(Color.WHITE);
        box.addView(t);
        box.addView(line(a));
        TextView b = new TextView(a);
        b.setText(body);
        b.setTextSize(13);
        b.setTextColor(Color.rgb(220, 220, 230));
        b.setLineSpacing(dp(a, 4), 1f);
        b.setPadding(0, dp(a, 12), 0, dp(a, 4));
        box.addView(b);
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.END);
        row.setPadding(0, dp(a, 14), 0, 0);
        TextView cancel = new TextView(a);
        cancel.setText("取消");
        cancel.setTextSize(13);
        cancel.setTextColor(Color.rgb(170, 170, 180));
        cancel.setPadding(dp(a, 18), dp(a, 6), dp(a, 18), dp(a, 6));
        TextView ok = new TextView(a);
        ok.setText(okText);
        ok.setTextSize(13);
        ok.setTextColor(Color.WHITE);
        ok.setBackgroundResource(R.drawable.dlg_ok);
        ok.setPadding(dp(a, 22), dp(a, 6), dp(a, 22), dp(a, 6));
        row.addView(cancel);
        row.addView(ok);
        box.addView(row);
        final android.app.AlertDialog d = new android.app.AlertDialog.Builder(a)
                .setView(box).create();
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        }
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
                if (onOk != null) onOk.run();
            }
        });
        d.show();
    }

    /** 把一个视图树整体变灰、不可点 */
    private static void grayAll(View v) {
        if (v == null) return;
        v.setEnabled(false);
        v.setAlpha(0.3f);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) grayAll(g.getChildAt(i));
        }
    }

    private static View line(Activity a) {
        View v = new View(a);
        v.setBackgroundColor(Color.WHITE);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return v;
    }

    /** 生成"已设额度"的每一行（名字 + 上限 + 提醒% + ×） */
    private static void fillLimits(final Activity a, final LinearLayout box) {
        box.removeAllViews();
        List<String[]> lim = AppRepo.limitedApps(a);
        if (lim.isEmpty()) {
            TextView t = new TextView(a);
            t.setText("· （还没添加，点右上角 +）");
            t.setTextSize(12);
            t.setTextColor(Color.rgb(150, 150, 160));
            t.setPadding(dp(a, 8), dp(a, 6), 0, dp(a, 8));
            box.addView(t);
            return;
        }
        for (String[] r : lim) {
            final String pkg = r[0];
            if (AppRepo.isWhitelisted(a, pkg)) continue;   // 白名单应用不显示额度行
            int min = 0;
            try {
                min = Integer.parseInt(r[1]);
            } catch (Throwable ignored) {
            }
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(a, 4), 0, dp(a, 4));

            TextView name = new TextView(a);
            name.setText(labelOf(a, pkg));
            name.setTextSize(13);
            name.setTextColor(Color.WHITE);
            row.addView(name, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            android.widget.EditText em = new android.widget.EditText(a);
            em.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            em.setTextSize(12);
            em.setHint("分");
            em.setText(String.valueOf(min));
            if (AppRepo.limitLocked(a, pkg)) {
                // 额度今天被锁：上限改不动（只由机 / 次日刷新改），提醒%照样能改
                em.setEnabled(false);
                em.setHint("已锁");
                em.setTextColor(Color.rgb(160, 160, 175));
            }
            row.addView(em, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 0.36f));

            android.widget.EditText ep = new android.widget.EditText(a);
            ep.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            ep.setTextSize(12);
            ep.setHint("%");
            int pv = AppRepo.getPct(a, pkg);
            if (pv > 0) ep.setText(String.valueOf(pv));
            row.addView(ep, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 0.28f));

            // 已锁：白色小锁图标（代码画，不依赖 png），点一下看下一次解锁时间
            // 未锁：显示「锁」，点了问时长
            final boolean lked = AppRepo.limitLocked(a, pkg);
            View lockBtn;
            if (lked) {
                android.widget.ImageView iv = new android.widget.ImageView(a);
                iv.setImageDrawable(new LockIcon(Color.rgb(238, 238, 246)));
                iv.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(a, 18), dp(a, 18));
                ilp.leftMargin = dp(a, 8);
                ilp.rightMargin = dp(a, 6);
                iv.setLayoutParams(ilp);
                iv.setContentDescription("额度已锁定");
                lockBtn = iv;
            } else {
                TextView lk = new TextView(a);
                lk.setText("锁");
                lk.setTextSize(12);
                lk.setTextColor(Color.rgb(205, 205, 215));
                lk.setPadding(dp(a, 8), 0, dp(a, 8), 0);
                lockBtn = lk;
            }
            lockBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (AppRepo.limitLocked(a, pkg)) {
                        showLockInfo(a, pkg);
                        return;
                    }
                    askHours(a, labelOf(a, pkg) + " 的额度锁多久", 24, new HoursCb() {
                        @Override
                        public void on(int hours) {
                            long until = System.currentTimeMillis() + (long) hours * 3600000L;
                            AppRepo.setLimitLockUntil(a, pkg, until);
                            Toast.makeText(a, labelOf(a, pkg) + " 锁至 " + fmtUntil(until),
                                    Toast.LENGTH_SHORT).show();
                            fillLimits(a, box);
                        }
                    });
                }
            });
            row.addView(lockBtn);
            TextView del = new TextView(a);
            del.setText("×");
            del.setTextSize(16);
            del.setTextColor(Color.rgb(215, 95, 95));
            del.setPadding(dp(a, 10), 0, dp(a, 10), 0);
            del.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (AppRepo.limitLocked(a, pkg)) {
                        Toast.makeText(a, "额度今天已锁，改不了（明天刷新或由机来改）",
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    AppRepo.setLimit(a, pkg, 0);
                    AppRepo.setPct(a, pkg, 0);
                    fillLimits(a, box);
                }
            });
            if (AppRepo.limitLocked(a, pkg)) del.setVisibility(android.view.View.GONE);
            row.addView(del);

            row.setTag(new Object[]{pkg, em, ep});
            box.addView(row);
        }
    }

    /** 选应用（加额度用）：搜索 + 勾选 + ✓；勾上的先给个默认 60 分钟 */
    private static void limitPicker(final Activity a, final Runnable after) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(a, 12), dp(a, 12), dp(a, 12), dp(a, 12));

        LinearLayout top = new LinearLayout(a);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(android.view.Gravity.CENTER_VERTICAL);
        final android.widget.EditText search = new android.widget.EditText(a);
        search.setSingleLine();
        search.setHint("搜索");
        search.setTextSize(13);
        top.addView(search, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button ok = new Button(a);
        ok.setText("✓");
        ok.setTextSize(12);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(dp(a, 38), dp(a, 30));
        olp.leftMargin = dp(a, 6);
        top.addView(ok, olp);
        box.addView(top);

        final Set<String> imes = AppRepo.enabledImePkgs(a);
        List<AppRepo.Item> items = new ArrayList<AppRepo.Item>(AppRepo.launchable(a));
        final List<android.widget.CheckBox> cbs = new ArrayList<android.widget.CheckBox>();
        final List<String> keys = new ArrayList<String>();
        final List<String> texts = new ArrayList<String>();
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        for (AppRepo.Item it : items) {
            if (it.system) continue;
            if (AppRepo.isWhitelisted(a, it.pkg)) continue;   // 白名单=免疫，不参与额度
            final android.widget.CheckBox cb = new android.widget.CheckBox(a);
            cb.setTextSize(12);
            cb.setText(it.label + "\n" + it.pkg);
            boolean has = AppRepo.getLimit(a, it.pkg) > 0;
            cb.setChecked(has);
            final boolean blue = imes.contains(it.pkg) || AppRepo.looksLikeIme(it.pkg);
            cb.setTextColor(has ? Color.rgb(100, 230, 150)
                    : (blue ? Color.rgb(90, 170, 255) : Color.rgb(232, 232, 238)));
            cb.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                    b.setTextColor(checked ? Color.rgb(100, 230, 150)
                            : (blue ? Color.rgb(90, 170, 255) : Color.rgb(232, 232, 238)));
                }
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = dp(a, 3);
            list.addView(cb, clp);
            cbs.add(cb);
            keys.add(it.pkg);
            texts.add((it.label + " " + it.pkg).toLowerCase());
        }

        FrameLayout fl = new FrameLayout(a);
        ScrollView sv = new ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        sv.setPadding(0, dp(a, 6), dp(a, 10), dp(a, 6));
        sv.addView(list, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        fl.addView(sv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        Glyphs.VScrollBar bar = new Glyphs.VScrollBar(a);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(a, 3),
                ViewGroup.LayoutParams.MATCH_PARENT);
        blp.gravity = android.view.Gravity.END | android.view.Gravity.TOP;
        blp.topMargin = dp(a, 6);
        blp.bottomMargin = dp(a, 6);
        blp.rightMargin = dp(a, 2);
        fl.addView(bar, blp);
        bar.bind(sv);
        box.addView(fl, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 380)));

        final android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(a)
                .setView(box).create();
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int st, int c, int af) {
            }

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c) {
            }

            @Override
            public void afterTextChanged(android.text.Editable e) {
                String q = e.toString().trim().toLowerCase();
                for (int i = 0; i < cbs.size(); i++) {
                    cbs.get(i).setVisibility(
                            (q.isEmpty() || texts.get(i).contains(q)) ? View.VISIBLE : View.GONE);
                }
            }
        });
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                for (int i = 0; i < cbs.size(); i++) {
                    String pkg = keys.get(i);
                    if (cbs.get(i).isChecked()) {
                        if (AppRepo.getLimit(a, pkg) <= 0) AppRepo.setLimit(a, pkg, 60);
                    } else {
                        AppRepo.setLimit(a, pkg, 0);
                        AppRepo.setPct(a, pkg, 0);
                    }
                }
                dlg.dismiss();
                if (after != null) after.run();
            }
        });
        dlg.show();
    }
    public static View statsPage(final Activity a) {
        ScrollView scroll = new ScrollView(a);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 24, 32, 64);

        final TextView tv = new TextView(a);
        tv.setTextSize(13);
        tv.setTextColor(Color.DKGRAY);
        root.addView(tv);

        Button refresh = new Button(a);
        refresh.setText("刷新统计");
        refresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                fillStats(a, tv);
            }
        });
        root.addView(refresh);

        fillStats(a, tv);

        scroll.addView(root);
        return scroll;
    }

    private static void fillStats(Activity a, TextView tv) {
        StringBuilder sb = new StringBuilder();
        sb.append("【今日使用排行】\n");
        java.util.List<String[]> list = AppRepo.todayTotals(a);
        if (list.isEmpty()) sb.append("  （暂无数据）\n");
        int n = 0;
        for (String[] row : list) {
            if (n++ >= 12) break;
            sb.append("  ").append(labelOf(a, row[0])).append("   ")
                    .append(mmss(Long.parseLong(row[1]))).append('\n');
        }
        sb.append("\n【当前被冻结】\n");
        Set<String> sus = AppRepo.getAllSuspended(a);
        if (sus.isEmpty()) sb.append("  （无）\n");
        for (String p : sus) sb.append("  ").append(labelOf(a, p)).append('\n');

        sb.append("\n【最近记录】\n");
        String log = AppRepo.getLog(a);
        sb.append(log.isEmpty() ? "  （暂无）\n" : log);
        tv.setText(sb.toString());
    }

    private static String labelOf(Activity a, String pkg) {
        try {
            android.content.pm.PackageManager pm = a.getPackageManager();
            android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence l = pm.getApplicationLabel(ai);
            if (l != null) return l.toString();
        } catch (Throwable ignored) {
        }
        return pkg;
    }

    private static String mmss(long s) {
        return String.format(java.util.Locale.getDefault(), "%02d:%02d", s / 60, s % 60);
    }
}