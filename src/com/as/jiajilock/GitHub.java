package com.as.jiajilock;

/**
 * 外部文本源地址。留空 = 只用 App 内置的那份（res/raw）。
 * 填了以后，打开页面时会在后台拉一次；拉不到就继续用缓存 / 内置。
 */
public final class GitHub {

    /** 仓库 README 的 raw 地址，例如
     *  https://raw.githubusercontent.com/<owner>/<repo>/main/README.md */
    public static final String README =
            "https://raw.githubusercontent.com/ASHI-x/jiaji-lock/main/README.md";

    /** 更新日志的 raw 地址（同上格式） */
    public static final String CHANGELOG = "";

    private GitHub() {
    }
}