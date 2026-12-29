#pragma once
// One set of actions for all three native menus. Kotlin owns their state and lifetime.
typedef struct LeafChoice {
    const char *label;
    const char *key;
    const struct LeafChoice *children;
} LeafChoice;
#define LEAF_ACTION(label, name) {label, name, NULL}
#define LEAF_SUB(label, menu) {label, NULL, menu}
#define LEAF_DIV {"", NULL, NULL}
#define LEAF_END {NULL, NULL, NULL}

static const LeafChoice moveChoices[] = {
    LEAF_ACTION("分组 1", "move-1"), LEAF_ACTION("分组 2", "move-2"), LEAF_ACTION("分组 3", "move-3"), LEAF_END
};
static const LeafChoice transformChoices[] = {
    LEAF_ACTION("向左旋转    1", "1"), LEAF_ACTION("向右旋转    2", "2"),
    LEAF_ACTION("水平镜像    3", "3"), LEAF_ACTION("垂直镜像    4", "4"), LEAF_DIV,
    LEAF_ACTION("放大    +", "+"), LEAF_ACTION("缩小    −", "-"),
    LEAF_ACTION("提高不透明度    ↑", "up"), LEAF_ACTION("降低不透明度    ↓", "down"),
    LEAF_END
};
static const LeafChoice pinChoices[] = {
#ifdef __APPLE__
    LEAF_ACTION("复制图片    ⌘C", "copy"), LEAF_ACTION("另存为 PNG…    ⌘S", "save"),
#else
    LEAF_ACTION("复制图片    Ctrl+C", "copy"), LEAF_ACTION("另存为 PNG…    Ctrl+S", "save"),
#endif
    LEAF_ACTION("复制原文", "original"),
    LEAF_DIV, LEAF_SUB("旋转、镜像与缩放", transformChoices),
    LEAF_ACTION("原始大小与不透明度    0", "reset"), LEAF_ACTION("缩略图    Shift + 双击", "thumbnail"),
    LEAF_ACTION("复制此处色值    Alt + C", "pixel"), LEAF_DIV,
    LEAF_ACTION("鼠标穿透    X", "passthrough"),
    LEAF_SUB("移到分组", moveChoices), LEAF_ACTION("隐藏所有贴图", "toggle"),
    LEAF_DIV, LEAF_ACTION("关闭贴图    Esc", "close"), LEAF_ACTION("永久移除    Shift + Esc", "destroy"), LEAF_END
};
static const LeafChoice replayChoices[] = {
    LEAF_ACTION("关闭", "replay-0"), LEAF_ACTION("最近 1 张", "replay-1"), LEAF_ACTION("最近 5 张", "replay-5"),
    LEAF_ACTION("最近 10 张", "replay-10"), LEAF_ACTION("最近 20 张", "replay-20"), LEAF_DIV,
    LEAF_ACTION("清空回放记录", "clear-replay"), LEAF_END
};
static const LeafChoice recoveryChoices[] = {
    LEAF_ACTION("关闭", "recover-0"), LEAF_ACTION("最近 1 张", "recover-1"), LEAF_ACTION("最近 5 张", "recover-5"),
    LEAF_ACTION("最近 10 张", "recover-10"), LEAF_DIV, LEAF_ACTION("清空找回列表", "forget"), LEAF_END
};
static const LeafChoice settingChoices[] = {
    LEAF_ACTION("截图失焦时取消", "blur"), LEAF_SUB("截图回放 · 仅本次运行", replayChoices),
    LEAF_SUB("关闭后可找回 · 仅本次运行", recoveryChoices), LEAF_ACTION("下次启动恢复打开的贴图", "persist"),
    LEAF_END
};
static const LeafChoice removeChoices[] = {
    LEAF_ACTION("移除分组 1 中的贴图…", "destroy-1"), LEAF_ACTION("移除分组 2 中的贴图…", "destroy-2"),
    LEAF_ACTION("移除分组 3 中的贴图…", "destroy-3"), LEAF_END
};
static const LeafChoice groupChoices[] = {
    LEAF_ACTION("显示所有分组", "group-0"), LEAF_DIV, LEAF_ACTION("分组 1", "group-1"),
    LEAF_ACTION("分组 2", "group-2"), LEAF_ACTION("分组 3", "group-3"), LEAF_DIV,
    LEAF_SUB("永久移除", removeChoices), LEAF_END
};
static const LeafChoice pasteChoices[] = {
    LEAF_ACTION("纯文本", "paste-text"), LEAF_ACTION("HTML 源码", "paste-html"),
    LEAF_ACTION("文件路径列表", "paste-files"), LEAF_END
};
static const LeafChoice boardChoices[] = {
    LEAF_SUB("按格式贴图", pasteChoices),
    LEAF_ACTION("找回刚关闭的贴图", "restore"), LEAF_ACTION("隐藏所有贴图", "toggle"),
    LEAF_ACTION("取消全部鼠标穿透", "restore-input"),
    LEAF_SUB("贴图分组", groupChoices), LEAF_SUB("选项", settingChoices), LEAF_END
};
static int leafText(int type, int id, const char *key, int flags) {
#ifdef __cplusplus
    return sendLeaf(type, id, flags, 0, 0, 0, 0, 0, 0, nullptr, key);
#else
    return sendLeaf(type, id, flags, .text = key);
#endif
}
static int leafFlags(int id, const LeafChoice *entry) {
    return entry->key ? leafText(PL_QUERY, id, entry->key, 0) : 0;
}
static int leafVisible(int id, const LeafChoice *entry) {
    return !entry->key || strcmp(entry->key, "original") || !(leafFlags(id, entry) & PL_DISABLED);
}
static const char *leafTitle(const LeafChoice *entry) {
    if (entry->key && !strcmp(entry->key, "toggle") && leafText(PL_QUERY, 0, "hidden", 0))
        return "重新显示贴图";
    return entry->label;
}
