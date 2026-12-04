/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

/**
 * 翻页状态机（模组 / 整合包 / 材质包 / 光影包列表共用）。
 *
 * <p>只做纯计算，方便单元测试：页码、每页条数、上一页/下一页是否可用、
 * 请求偏移量、以及「翻过头了自动退回上一页」的纠正。
 *
 * <p>为什么单独抽出来：之前每个面板各写一套 if，出现了两类 bug：
 * <ul>
 *   <li><b>页 2 又从头开始</b>：翻页后调用「搜索」时把 page 重置成 0，看起来像没翻；</li>
 *   <li><b>只更新一半</b>：推荐页把精选清单又拼到第 2 页，导致一半内容重复、
 *       另一半才是新内容。</li>
 * </ul>
 */
public final class Pager {

    private final int pageSize;
    private int page;
    private boolean hasNext;
    private boolean recommend;

    public Pager(int pageSize) {
        this.pageSize = Math.max(1, pageSize);
    }

    public int pageSize() {
        return pageSize;
    }

    public int page() {
        return page;
    }

    /** 当前页的请求偏移量。 */
    public int offset() {
        return page * pageSize;
    }

    public boolean canPrev() {
        return page > 0;
    }

    public boolean canNext() {
        return hasNext;
    }

    /** 当前列表是否是「推荐」模式（翻页时要保持同一模式）。 */
    public boolean isRecommend() {
        return recommend;
    }

    /** 新一轮搜索（关键词变化 / 切换分类）时调用。 */
    public void reset(boolean recommend) {
        this.page = 0;
        this.hasNext = false;
        this.recommend = recommend;
    }

    /**
     * 一次请求完成后更新状态。
     *
     * @param liveCount 服务端返回的条数（不含精选合并），用来判断有没有下一页
     * @return 实际页码（如果翻过头被自动退回，这里会返回修正后的页码）
     */
    public int onResult(int liveCount) {
        hasNext = liveCount >= pageSize;
        return page;
    }

    /** 翻页；返回翻页后的页码（不合法时保持原页码）。 */
    public int turn(int delta) {
        int target = page + delta;
        if (target < 0) {
            return page;
        }
        if (delta > 0 && !hasNext) {
            return page;
        }
        page = target;
        return page;
    }

    /**
     * 翻到空页时自动退回上一页（避免「下一页」按出去看到空白列表）。
     *
     * @return 是否发生了回退
     */
    public boolean recoverFromEmpty() {
        if (page > 0) {
            page--;
            hasNext = true;
            return true;
        }
        hasNext = false;
        return false;
    }

    public String label() {
        return "第 " + (page + 1) + " 页";
    }
}
