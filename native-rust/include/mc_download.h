/*
 * mc_download —— 忘却的旋律启动器下载核心 · C ABI
 *
 * 这个动态库可以脱离启动器单独发布：所有函数都是纯 C 接口，
 * 返回 UTF-8 JSON 字符串，用完必须调用 mcx_free()。
 *
 *   void *lib = dlopen("mc_download.dll", RTLD_NOW);
 *   char *(*scan)(const char *) = dlsym(lib, "mcx_scan_versions");
 *   char *json = scan("C:/Users/me/.minecraft");
 *   puts(json);
 *   ((void (*)(char *))dlsym(lib, "mcx_free"))(json);
 *
 * 编译：gcc demo.c -o demo -L. -lmc_download
 *      （Windows: link mc_download.lib 或用 LoadLibrary/GetProcAddress 动态加载）
 */
#ifndef MC_DOWNLOAD_H
#define MC_DOWNLOAD_H

#include <stdint.h>

#ifdef _WIN32
#  define MCX_API __declspec(dllimport)
#else
#  define MCX_API
#endif

#ifdef __cplusplus
extern "C" {
#endif

/* 进度回调：返回 0 = 请求取消，非 0 = 继续。current 为当前文件名（UTF-8）。 */
typedef int (*mcx_progress_fn)(uint64_t done, uint64_t total,
                               uint64_t files_done, uint64_t files_total,
                               const char *current, void *user);

/* 日志回调：message 为 UTF-8 文本。 */
typedef void (*mcx_log_fn)(const char *message, void *user);

/* 库版本号（如 "4.9.0"）。返回值需 mcx_free。 */
MCX_API char *mcx_version(void);

/* 释放本库返回的任意字符串。传 NULL 安全。 */
MCX_API void mcx_free(char *text);

/*
 * 扫描本地版本目录。
 * 返回 {"ok":true,"elapsedMs":N,
 *       "installed":[{"id","type","releaseTime","inheritsFrom","base","loader",
 *                     "javaMajor","size","intermediate","broken"}...],
 *       "incomplete":[...]}
 */
MCX_API char *mcx_scan_versions(const char *game_dir);

/*
 * 拉取远程版本清单。source_json 形如
 *   {"id":"official","pistonMeta":"https://piston-meta.mojang.com", ...}
 * 传 NULL 使用官方源；include_snapshots 非 0 时包含快照。
 */
MCX_API char *mcx_manifest(const char *source_json, int include_snapshots);

/*
 * 下载 / 校验一个版本的全部文件（阻塞）。
 * config_json 字段：
 *   gameDir, versionId, concurrency(默认 8), verifySha1(默认 true),
 *   platformOs("windows"/"linux"/"osx"), arch("x64"/"aarch64"), source
 * 返回 {"ok":true,"id","mainClass","classpath":[...]} 或 {"ok":false,"error"}。
 */
MCX_API char *mcx_install(const char *config_json,
                          mcx_progress_fn progress,
                          mcx_log_fn log,
                          void *user);

/*
 * 内容搜索（Modrinth / CurseForge）。这是"服务层"的一部分：
 * 原来整个在 Java 侧，现在与下载核心共用同一套 HTTP/JSON 实现。
 *
 * request_json 字段：
 *   source("modrinth"/"curseforge"), kind("mod"/"resourcepack"/"shader"/"modpack"),
 *   query, loader, mc, sort, offset, limit(1..50),
 *   curseforgeKey（官方 API 必填，镜像忽略）, curseforgeBase（留空用镜像 → 官方）
 *
 * 返回项目数组：[{"id","slug","title","description","author","downloads",
 *                "iconUrl","projectType","source","cfId"}, ...]
 * 失败返回 {"ok":false,"error":"..."}。
 */
MCX_API char *mcx_content_search(const char *request_json);

/*
 * 某个项目的文件列表。
 * request_json 字段：source, projectId, cfId, loader, mc, curseforgeKey, curseforgeBase
 *
 * 返回文件数组：[{"id","name","versionNumber","gameVersions","loaders","fileName",
 *                "size","versionType","source","cfId","cfFileId","fileUrl"}, ...]
 * gameVersions / loaders 是空格分隔的字符串（与启动器内部约定一致）。
 */
MCX_API char *mcx_content_versions(const char *request_json);

#ifdef __cplusplus
}
#endif

#endif /* MC_DOWNLOAD_H */

/**
 * 加载器版本目录（Fabric / Quilt / Forge / NeoForge）。
 *
 * 请求：{"type":"fabric|quilt|forge|neoforge",
 *        "mode":"game|loader",     // game=该加载器支持的游戏版本；loader=某游戏版本的加载器版本
 *        "mc":"1.20.1",            // mode=loader 时必填
 *        "fabricMeta":"",          // 以下四个留空则用官方地址
 *        "quiltMeta":"",
 *        "neoforgeMaven":"",
 *        "forgePromotions":""}
 *
 * 返回：字符串数组 JSON，新的在前，如 ["0.16.9","0.16.8"]。
 *       出错返回 {"ok":false,"error":"…"}。
 */
MCX_API char *mcx_loader_versions(const char *request_json);

/** Modrinth 支持的游戏版本（仅正式版，新的在前）。返回字符串数组 JSON。 */
MCX_API char *mcx_game_versions(void);

/** 按文件 SHA-1 反查版本，返回版本对象 JSON（字段见 mcx_content_versions）。 */
MCX_API char *mcx_version_by_hash(const char *sha1);
