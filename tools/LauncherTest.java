import com.forgottenmelody.util.Json;
import com.forgottenmelody.mc.VersionInfo;
import com.forgottenmelody.auth.AuthResult;
import java.util.*;

public class LauncherTest {
    static int passed = 0;
    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
        passed++;
        System.out.println("  OK: " + msg);
    }
    public static void main(String[] args) throws Exception {
        String uni = "\\" + "u4f60" + "\\" + "u597d"; // 字面量 \u4f60\u597d
        Object o = Json.parse("{\"a\":[1,2,3],\"b\":{\"c\":\"hi" + uni + "\"},\"d\":true,\"e\":null,\"f\":1.5}");
        Map<?,?> m = Json.obj(o);
        check(Json.list(m.get("a")).size() == 3, "JSON 数组");
        check("hi\u4f60\u597d".equals(Json.str(Json.obj(m.get("b")).get("c"))), "JSON Unicode 转义");
        check(Json.bool(m.get("d"), false), "JSON 布尔");
        check(m.get("e") == null, "JSON null");
        check(Json.num(m.get("f"), 0) == 1.5, "JSON 数字");

        String legacy = "{\"id\":\"1.8.9\",\"type\":\"release\",\"mainClass\":\"net.minecraft.client.main.Main\"," +
            "\"minecraftArguments\":\"--username ${auth_player_name} --uuid ${auth_uuid}\"," +
            "\"assetIndex\":{\"id\":\"1.8\",\"url\":\"http://x/index.json\",\"sha1\":\"abc\",\"size\":123}," +
            "\"downloads\":{\"client\":{\"url\":\"http://x/1.8.9.jar\",\"sha1\":\"def\",\"size\":456}}," +
            "\"libraries\":[{\"name\":\"org.lwjgl.lwjgl:lwjgl:2.9.1\"}," +
            "{\"name\":\"org.lwjgl.lwjgl:lwjgl:2.9.1\",\"natives\":{\"windows\":\"natives-windows\",\"linux\":\"natives-linux\"}}]}";
        VersionInfo vi = VersionInfo.parse(legacy);
        check("1.8.9".equals(vi.id), "旧版 id");
        check(vi.minecraftArguments.contains("${auth_player_name}"), "旧版参数字符串");
        check(vi.libraries.size() == 2, "旧版库数量");
        check(vi.libraries.get(0).natives.isEmpty(), "普通库无 natives");
        check("natives-linux".equals(vi.libraries.get(1).natives.get("linux")), "natives 分类器");
        check("1.8.9.jar".equals(vi.jarName), "客户端 jar 名");

        String modern = "{\"id\":\"1.20.1\",\"mainClass\":\"net.minecraft.client.main.Main\"," +
            "\"arguments\":{\"game\":[\"--username\",\"${auth_player_name}\"],\"jvm\":[\"-cp\",\"${classpath}\",\"-Djava.library.path=${natives_directory}\"]}," +
            "\"assetIndex\":{\"id\":\"5\",\"url\":\"http://x\",\"sha1\":\"x\",\"size\":1}," +
            "\"downloads\":{\"client\":{\"url\":\"http://x/1.20.1.jar\",\"sha1\":\"x\",\"size\":1}}," +
            "\"libraries\":[{\"name\":\"com.mojang:netty:1.6\",\"downloads\":{\"artifact\":{\"path\":\"com/mojang/netty/1.6/netty-1.6.jar\",\"url\":\"http://x/netty.jar\",\"sha1\":\"x\",\"size\":1}}}]}";
        VersionInfo vi2 = VersionInfo.parse(modern);
        check(vi2.jvmArguments.size() == 3, "新版 jvm 参数");
        check(vi2.gameArguments.size() == 2, "新版 game 参数");
        check("com/mojang/netty/1.6/netty-1.6.jar".equals(vi2.libraries.get(0).artifactPath), "构件 path");

        String forge = "{\"id\":\"1.7.10-Forge10.13.4.1614-1.7.10\",\"mainClass\":\"net.minecraft.launchwrapper.Launch\"," +
            "\"inheritsFrom\":\"1.7.10\",\"jar\":\"1.7.10-Forge10.13.4.1614-1.7.10.jar\"," +
            "\"libraries\":[{\"name\":\"net.minecraftforge:forge:1.7.10-10.13.4.1614-1.7.10\"}]}";
        VersionInfo forgeVi = VersionInfo.parse(forge);
        forgeVi.merge(vi);
        check(forgeVi.libraries.size() == 3, "Forge 合并库数量");
        check(forgeVi.libraries.get(0).name.startsWith("net.minecraftforge"), "Forge 库在前");
        check("net.minecraft.launchwrapper.Launch".equals(forgeVi.mainClass), "Forge mainClass 保留");

        Map<String,String> props = new LinkedHashMap<String,String>();
        props.put("textures", "eyJ0ZXh0dXJlcyI6e319");
        AuthResult ar = new AuthResult("tok", "client", "uuid", "Steve", "mojang", props);
        check(ar.userPropertiesJson().contains("textures"), "userProperties JSON");
        check("token:tok:uuid".equals(ar.legacySession()), "旧版会话格式");

        System.out.println("\n全部通过：" + passed + " 项");
    }
}
