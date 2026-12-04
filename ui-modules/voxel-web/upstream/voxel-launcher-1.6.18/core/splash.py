# -*- coding: utf-8 -*-
"""启动画面（纯 Win32 / ctypes，不依赖 tkinter / 额外进程）。

只有在启动超过 ~1.1 秒、主窗口还没显示时才弹出来；主窗口一显示立刻关闭。
它不改变真实启动耗时，只是让冷启动（WebView2 / 杀软扫描）期间有反馈。
"""
import ctypes
import os
import sys
import threading
import time
from ctypes import wintypes

IS_WIN = sys.platform == "win32"

_WM_DESTROY = 0x0002
_WM_CLOSE = 0x0010
_WM_PAINT = 0x000F
_WM_ERASEBKGND = 0x0014

_WS_POPUP = 0x80000000
_WS_EX_TOPMOST = 0x00000008
_WS_EX_TOOLWINDOW = 0x00000080
_SW_SHOWNOACTIVATE = 5
_DI_NORMAL = 3
_IMAGE_ICON = 1
_LR_LOADFROMFILE = 0x00000010
_DT_LEFT = 0x00000000
_DT_SINGLELINE = 0x00000020
_DT_VCENTER = 0x00000004
_TRANSPARENT = 1

_LRESULT = ctypes.c_ssize_t
_WNDPROC = ctypes.WINFUNCTYPE(_LRESULT, wintypes.HWND, wintypes.UINT,
                              wintypes.WPARAM, wintypes.LPARAM)


class _WNDCLASSW(ctypes.Structure):
    _fields_ = [
        ("style", wintypes.UINT),
        ("lpfnWndProc", _WNDPROC),
        ("cbClsExtra", ctypes.c_int),
        ("cbWndExtra", ctypes.c_int),
        ("hInstance", wintypes.HINSTANCE),
        ("hIcon", wintypes.HICON),
        ("hCursor", wintypes.HANDLE),
        ("hbrBackground", wintypes.HBRUSH),
        ("lpszMenuName", wintypes.LPCWSTR),
        ("lpszClassName", wintypes.LPCWSTR),
    ]


class _PAINTSTRUCT(ctypes.Structure):
    _fields_ = [
        ("hdc", wintypes.HDC),
        ("fErase", wintypes.BOOL),
        ("rcPaint", wintypes.RECT),
        ("fRestore", wintypes.BOOL),
        ("fIncUpdate", wintypes.BOOL),
        ("rgbReserved", ctypes.c_byte * 32),
    ]


if IS_WIN:
    _u = ctypes.WinDLL("user32")
    _g = ctypes.WinDLL("gdi32")
    _k = ctypes.WinDLL("kernel32")

    _k.GetModuleHandleW.restype = wintypes.HMODULE
    _k.GetModuleHandleW.argtypes = [wintypes.LPCWSTR]
    _u.RegisterClassW.restype = wintypes.ATOM
    _u.RegisterClassW.argtypes = [ctypes.POINTER(_WNDCLASSW)]
    _u.CreateWindowExW.restype = wintypes.HWND
    _u.CreateWindowExW.argtypes = [
        wintypes.DWORD, wintypes.LPCWSTR, wintypes.LPCWSTR, wintypes.DWORD,
        ctypes.c_int, ctypes.c_int, ctypes.c_int, ctypes.c_int,
        wintypes.HWND, wintypes.HMENU, wintypes.HINSTANCE, wintypes.LPVOID]
    _u.LoadImageW.restype = wintypes.HANDLE
    _u.LoadImageW.argtypes = [wintypes.HINSTANCE, wintypes.LPCWSTR, wintypes.UINT,
                              ctypes.c_int, ctypes.c_int, wintypes.UINT]
    _u.BeginPaint.restype = wintypes.HDC
    _u.BeginPaint.argtypes = [wintypes.HWND, ctypes.POINTER(_PAINTSTRUCT)]
    _u.EndPaint.argtypes = [wintypes.HWND, ctypes.POINTER(_PAINTSTRUCT)]
    _u.GetClientRect.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.RECT)]
    _u.DrawTextW.argtypes = [wintypes.HDC, wintypes.LPCWSTR, ctypes.c_int,
                             ctypes.POINTER(wintypes.RECT), wintypes.UINT]
    _g.SetBkMode.argtypes = [wintypes.HDC, ctypes.c_int]
    _g.SetTextColor.argtypes = [wintypes.HDC, wintypes.COLORREF]
    _u.SetWindowRgn.argtypes = [wintypes.HWND, wintypes.HRGN, wintypes.BOOL]
    _u.DestroyWindow.argtypes = [wintypes.HWND]
    _u.DestroyIcon.argtypes = [wintypes.HICON]
    _u.ShowWindow.argtypes = [wintypes.HWND, ctypes.c_int]
    _u.UpdateWindow.argtypes = [wintypes.HWND]
    _u.SetWindowPos.argtypes = [wintypes.HWND, wintypes.HWND, ctypes.c_int,
                                ctypes.c_int, ctypes.c_int, ctypes.c_int, wintypes.UINT]
    _u.DefWindowProcW.restype = _LRESULT
    _u.DefWindowProcW.argtypes = [wintypes.HWND, wintypes.UINT,
                                  wintypes.WPARAM, wintypes.LPARAM]
    _u.PostQuitMessage.argtypes = [ctypes.c_int]
    _u.SetThreadDpiAwarenessContext.restype = wintypes.HANDLE
    _u.SetThreadDpiAwarenessContext.argtypes = [wintypes.HANDLE]
    _u.GetDpiForSystem.restype = wintypes.UINT
    _u.GetMessageW.argtypes = [ctypes.POINTER(wintypes.MSG), wintypes.HWND,
                               wintypes.UINT, wintypes.UINT]
    _u.TranslateMessage.argtypes = [ctypes.POINTER(wintypes.MSG)]
    _u.DispatchMessageW.restype = _LRESULT
    _u.DispatchMessageW.argtypes = [ctypes.POINTER(wintypes.MSG)]
    _u.PostMessageW.argtypes = [wintypes.HWND, wintypes.UINT,
                                wintypes.WPARAM, wintypes.LPARAM]

    _u.FillRect.argtypes = [wintypes.HDC, ctypes.POINTER(wintypes.RECT), wintypes.HBRUSH]
    _g.CreateSolidBrush.restype = wintypes.HBRUSH
    _g.CreateSolidBrush.argtypes = [wintypes.COLORREF]
    _g.CreateFontW.restype = wintypes.HFONT
    _g.CreateFontW.argtypes = [ctypes.c_int] * 13 + [wintypes.LPCWSTR]
    _g.SelectObject.restype = wintypes.HGDIOBJ
    _g.SelectObject.argtypes = [wintypes.HDC, wintypes.HGDIOBJ]
    _g.DeleteObject.argtypes = [wintypes.HGDIOBJ]
    _g.CreateRoundRectRgn.restype = wintypes.HRGN
    _g.CreateRoundRectRgn.argtypes = [ctypes.c_int] * 6
    _u.DrawIconEx.argtypes = [wintypes.HDC, ctypes.c_int, ctypes.c_int, wintypes.HICON,
                              ctypes.c_int, ctypes.c_int, wintypes.UINT,
                              wintypes.HBRUSH, wintypes.UINT]


_lock = threading.Lock()
_state = {"hwnd": None, "thread": None, "hicon": None, "font1": None,
          "font2": None, "brush": None, "closing": False}


def _paint(hwnd):
    ps = _PAINTSTRUCT()
    hdc = _u.BeginPaint(hwnd, ctypes.byref(ps))
    try:
        rc = wintypes.RECT()
        _u.GetClientRect(hwnd, ctypes.byref(rc))
        _u.FillRect(hdc, ctypes.byref(rc), _state["brush"])
        k = _state.get("scale", 1.0)
        if _state.get("hicon"):
            _u.DrawIconEx(hdc, int(30 * k), int(38 * k), _state["hicon"],
                          int(64 * k), int(64 * k), 0, None, _DI_NORMAL)
        _g.SetBkMode(hdc, _TRANSPARENT)
        old = _g.SelectObject(hdc, _state["font1"])
        _g.SetTextColor(hdc, 0x00F2F4F8)
        tr = wintypes.RECT(int(112 * k), int(40 * k), rc.right - int(16 * k), int(78 * k))
        _u.DrawTextW(hdc, "Voxel Launcher", -1, ctypes.byref(tr),
                     _DT_LEFT | _DT_SINGLELINE | _DT_VCENTER)
        _g.SelectObject(hdc, _state["font2"])
        _g.SetTextColor(hdc, 0x00A8B0C0)
        tr2 = wintypes.RECT(int(114 * k), int(80 * k), rc.right - int(16 * k), int(112 * k))
        _u.DrawTextW(hdc, "正在启动…", -1, ctypes.byref(tr2),
                     _DT_LEFT | _DT_SINGLELINE | _DT_VCENTER)
        _g.SelectObject(hdc, old)
    finally:
        _u.EndPaint(hwnd, ctypes.byref(ps))


def _wndproc(hwnd, msg, wparam, lparam):
    if msg == _WM_PAINT:
        try:
            _paint(hwnd)
        except Exception:
            pass
        return 0
    if msg == _WM_ERASEBKGND:
        return 1
    if msg == _WM_CLOSE:
        _u.DestroyWindow(hwnd)
        return 0
    if msg == _WM_DESTROY:
        try:
            for k in ("font1", "font2", "brush"):
                if _state.get(k):
                    _g.DeleteObject(_state[k])
            if _state.get("hicon"):
                _u.DestroyIcon(_state["hicon"])
        except Exception:
            pass
        _state.update({"hwnd": None, "hicon": None, "font1": None,
                       "font2": None, "brush": None})
        _u.PostQuitMessage(0)
        return 0
    return _u.DefWindowProcW(hwnd, msg, wparam, lparam)


_wndproc_ref = _WNDPROC(_wndproc)


def _run(icon_path):
    try:
        _u.SetThreadDpiAwarenessContext(-4)   # PER_MONITOR_AWARE_V2，避免 WebView 初始化后窗口被 DPI 重算
    except Exception:
        pass
    try:
        scale = max(1.0, _u.GetDpiForSystem() / 96.0)
    except Exception:
        scale = 1.0
    _state["scale"] = scale
    hinst = _k.GetModuleHandleW(None)
    cls = "YSXMSplashWnd"
    wc = _WNDCLASSW()
    wc.lpfnWndProc = _wndproc_ref
    wc.hInstance = hinst
    wc.lpszClassName = cls
    if not _u.RegisterClassW(ctypes.byref(wc)):
        return
    sw = _u.GetSystemMetrics(0)
    sh = _u.GetSystemMetrics(1)
    w, h = int(440 * scale), int(176 * scale)
    x = max(0, (sw - w) // 2)
    y = max(0, (sh - h) // 2)
    hwnd = _u.CreateWindowExW(
        _WS_EX_TOPMOST | _WS_EX_TOOLWINDOW, cls, "YSXM Splash", _WS_POPUP,
        x, y, w, h, None, None, hinst, None)
    if not hwnd:
        return
    try:
        rgn = _g.CreateRoundRectRgn(0, 0, w + 1, h + 1, int(22 * scale), int(22 * scale))
        if rgn:
            _u.SetWindowRgn(hwnd, rgn, True)
    except Exception:
        pass
    _state["brush"] = _g.CreateSolidBrush(0x00221712)     # COLORREF: #121722
    _state["font1"] = _g.CreateFontW(-int(26 * scale), 0, 0, 0, 600, 0, 0, 0, 1, 0, 0, 0, 0,
                                     "Microsoft YaHei UI")
    _state["font2"] = _g.CreateFontW(-int(16 * scale), 0, 0, 0, 400, 0, 0, 0, 1, 0, 0, 0, 0,
                                     "Microsoft YaHei UI")
    if icon_path and os.path.isfile(icon_path):
        _state["hicon"] = _u.LoadImageW(None, icon_path, _IMAGE_ICON,
                                        int(64 * scale), int(64 * scale), _LR_LOADFROMFILE)
    with _lock:
        _state["hwnd"] = hwnd
        should_close = _state["closing"]
    if should_close:
        _u.PostMessageW(hwnd, _WM_CLOSE, 0, 0)
        return
    _u.ShowWindow(hwnd, _SW_SHOWNOACTIVATE)
    _u.SetWindowPos(hwnd, -1, 0, 0, 0, 0, 0x0001 | 0x0002 | 0x0010 | 0x0040)  # TOPMOST + SHOWWINDOW
    _u.UpdateWindow(hwnd)
    msg = wintypes.MSG()
    while _u.GetMessageW(ctypes.byref(msg), None, 0, 0) > 0:
        _u.TranslateMessage(ctypes.byref(msg))
        _u.DispatchMessageW(ctypes.byref(msg))


def show(icon_path="", delay=0.0):
    """延迟 delay 秒再显示；调用方自己控制何时关。"""
    if not IS_WIN or _state["hwnd"] or _state["thread"]:
        return

    def work():
        if delay:
            time.sleep(delay)
        with _lock:
            if _state["closing"]:
                return
        try:
            _run(icon_path)
        except Exception:
            pass

    t = threading.Thread(target=work, name="splash", daemon=True)
    _state["thread"] = t
    t.start()


def close():
    with _lock:
        _state["closing"] = True
        hwnd = _state["hwnd"]
    if hwnd:
        try:
            _u.PostMessageW(hwnd, _WM_CLOSE, 0, 0)
        except Exception:
            pass
