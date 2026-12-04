# -*- coding: utf-8 -*-
"""后台任务管理：进度、日志、取消"""
import time
import uuid
import threading
import traceback


class Task:
    def __init__(self, title, kind="task", download_source="auto"):
        self.id = uuid.uuid4().hex[:10]
        self.title = title
        self.kind = kind
        self.download_source = download_source
        self.status = "running"      # running | done | error | cancelled
        self.percent = 0.0
        self.message = "准备中..."
        self.logs = []
        self.error = None
        self.result = None
        self.started = time.time()
        self.finished = None
        self.cancel_event = threading.Event()
        self._lock = threading.Lock()

    def log(self, msg):
        with self._lock:
            line = "[%s] %s" % (time.strftime("%H:%M:%S"), str(msg))
            self.logs.append(line)
            if len(self.logs) > 800:
                del self.logs[:200]

    def progress(self, pct, msg=None):
        with self._lock:
            try:
                self.percent = max(0.0, min(100.0, float(pct)))
            except Exception:
                pass
            if msg:
                self.message = msg

    def cancelled(self):
        return self.cancel_event.is_set()

    def to_dict(self, with_logs=True):
        d = {
            "id": self.id,
            "title": self.title,
            "kind": self.kind,
            "status": self.status,
            "percent": round(self.percent, 1),
            "message": self.message,
            "error": self.error,
            "result": self.result,
            "started": self.started,
            "finished": self.finished,
        }
        if with_logs:
            with self._lock:
                d["logs"] = self.logs[-200:]
        return d


class TaskManager:
    def __init__(self):
        self.tasks = {}
        self.lock = threading.Lock()

    def create(self, title, fn, kind="task", download_source="auto"):
        t = Task(title, kind, download_source)
        with self.lock:
            # 只保留最近 60 个
            if len(self.tasks) > 60:
                for k in list(self.tasks.keys())[:20]:
                    if self.tasks[k].status != "running":
                        self.tasks.pop(k, None)
            self.tasks[t.id] = t

        def runner():
            try:
                t.log("任务开始：%s" % title)
                res = fn(t)
                if t.cancelled():
                    t.status = "cancelled"
                    t.message = "已取消"
                else:
                    t.status = "done"
                    t.percent = 100
                    t.message = t.message if t.percent >= 100 else "完成"
                    t.result = res
                    t.log("任务完成 ✓")
            except Exception as e:
                if t.cancelled():
                    t.status = "cancelled"
                    t.message = "已取消"
                    t.log("任务已取消（已下载的文件会保留，下次会续传）")
                else:
                    t.status = "error"
                    t.error = str(e)
                    t.message = "失败：%s" % str(e)[:200]
                    t.log("错误：%s" % e)
                    t.log(traceback.format_exc()[-1500:])
            finally:
                t.finished = time.time()

        threading.Thread(target=runner, daemon=True).start()
        return t

    def get(self, tid):
        return self.tasks.get(tid)

    def cancel(self, tid):
        t = self.tasks.get(tid)
        if t and t.status == "running":
            t.cancel_event.set()
            t.log("收到取消请求...")
            return True
        return False

    def active(self):
        return [t.to_dict(False) for t in self.tasks.values() if t.status == "running"]


TASKS = TaskManager()
