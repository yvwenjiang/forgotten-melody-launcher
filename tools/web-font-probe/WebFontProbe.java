/*
 * 未尽之弦 · 内嵌网页中文字体探针 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE。
 *
 * 为什么需要它：汉字变成「空心方框」时，四个字画出来是**同一个位图**。
 * 所以判据很直接——在页面的 canvas 里画「中 / 文 / 测」，取它们的像素指纹：
 *
 *   指纹全相同  → 豆腐块（字体没生效）
 *   指纹不全相同 → 真字形（修好了）
 *
 * 用法见 scripts/web-font-probe.sh（它会起服务、跑两遍：带字体 / 去掉字体做对照）。
 */
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.web.WebView;
import javafx.stage.Stage;

public final class WebFontProbe extends Application {

    private static final String MEASURE = String.join(" ",
            "(function(){",
            "  var fam=getComputedStyle(document.body).fontFamily;",
            "  function draw(ch){",
            "    var c=document.createElement('canvas'); c.width=48; c.height=48;",
            "    var x=c.getContext('2d'); x.fillStyle='#fff'; x.fillRect(0,0,48,48);",
            "    x.fillStyle='#000'; x.font='40px '+fam; x.textBaseline='top'; x.fillText(ch,0,0);",
            "    return c.toDataURL();",
            "  }",
            "  var set={}; set[draw('\u4e2d')]=1; set[draw('\u6587')]=1; set[draw('\u6d4b')]=1;",
            "  return JSON.stringify({distinct:Object.keys(set).length,",
            "    fontsCss:!!document.querySelector('link[href=\"/fonts.css\"]'), family:fam});",
            "})()");

    private static final String DROP = String.join(" ",
            "(function(){",
            "  var l=document.querySelector('link[href=\"/fonts.css\"]');",
            "  if(l){ l.parentNode.removeChild(l); }",
            "  document.body.style.fontFamily='sans-serif';",
            "  return 'dropped';",
            "})()");

    public static void main(String[] args) {
        launch(args);
    }

    @Override
    public void start(Stage stage) {
        WebView view = new WebView();
        boolean drop = Boolean.parseBoolean(System.getProperty("probe.drop", "false"));
        view.getEngine().load(System.getProperty("probe.url", "http://127.0.0.1:8736/"));
        stage.setScene(new Scene(view, 1000, 700));
        stage.show();
        view.getEngine().getLoadWorker().stateProperty().addListener((o, old, now) -> {
            if (now != javafx.concurrent.Worker.State.SUCCEEDED) {
                return;
            }
            new Thread(() -> {
                try { Thread.sleep(4000); } catch (InterruptedException ignored) { }
                Platform.runLater(() -> {
                    try {
                        if (drop) {
                            view.getEngine().executeScript(DROP);
                        }
                        System.out.println("PROBE " + view.getEngine().executeScript(MEASURE));
                    } catch (Throwable t) {
                        System.out.println("PROBE {\"error\":\"" + t + "\"}");
                    }
                    Platform.exit();
                });
            }).start();
        });
    }
}
