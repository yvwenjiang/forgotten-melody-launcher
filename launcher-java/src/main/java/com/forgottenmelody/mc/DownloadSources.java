package com.forgottenmelody.mc;

/**
 * 内置下载源注册表。
 *
 * <p>原版启动器依赖 mcsky.net / googlecode / s3.amazonaws.com 等已停用的地址；
 * 重制版内置官方 Mojang 源与 BMCLAPI 镜像，可在设置中切换。
 */
public final class DownloadSources {

    /** 官方源：piston-meta / launchermeta / launcher / libraries / resources / Forge 官方仓库。 */
    public static final DownloadSource OFFICIAL = new DownloadSource(
            "official", "官方源 (Mojang)",
            "https://piston-meta.mojang.com",
            "https://piston-data.mojang.com",
            "https://launchermeta.mojang.com",
            "https://launcher.mojang.com",
            "https://libraries.minecraft.net",
            "https://resources.download.minecraft.net",
            "https://files.minecraftforge.net",
            "https://maven.minecraftforge.net",
            null);

    /** BMCLAPI 镜像：国内可用的 Mojang 资源镜像。 */
    public static final DownloadSource BMCLAPI = new DownloadSource(
            "bmclapi", "BMCLAPI 镜像",
            "https://bmclapi2.bangbang93.com",
            "https://bmclapi2.bangbang93.com",
            "https://bmclapi2.bangbang93.com",
            "https://bmclapi2.bangbang93.com",
            "https://bmclapi2.bangbang93.com/maven",
            "https://bmclapi2.bangbang93.com/assets",
            "https://bmclapi2.bangbang93.com",
            "https://bmclapi2.bangbang93.com/maven",
            "https://bmclapi2.bangbang93.com/version/{id}/json",
            "https://bmclapi2.bangbang93.com/fabric-meta",
            "https://bmclapi2.bangbang93.com/maven");

    private static final DownloadSource[] ALL = {OFFICIAL, BMCLAPI};

    private DownloadSources() {
    }

    public static DownloadSource[] all() {
        return ALL;
    }

    public static DownloadSource byId(String id) {
        if (id != null) {
            for (DownloadSource s : ALL) {
                if (s.id.equals(id)) {
                    return s;
                }
            }
        }
        return OFFICIAL;
    }
}
