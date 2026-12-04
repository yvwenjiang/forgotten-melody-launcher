# -*- coding: utf-8 -*-
"""调用 Windows 原生文件 / 文件夹选择框（纯 ctypes，不启动任何子进程）"""
import os
import ctypes
from ctypes import wintypes

from .util import IS_WIN

if IS_WIN:
    _comdlg32 = ctypes.WinDLL("comdlg32", use_last_error=True)
    _shell32 = ctypes.WinDLL("shell32", use_last_error=True)
    _ole32 = ctypes.WinDLL("ole32", use_last_error=True)


class OPENFILENAMEW(ctypes.Structure):
    _fields_ = [
        ("lStructSize", wintypes.DWORD),
        ("hwndOwner", wintypes.HWND),
        ("hInstance", wintypes.HINSTANCE),
        ("lpstrFilter", wintypes.LPCWSTR),
        ("lpstrCustomFilter", wintypes.LPWSTR),
        ("nMaxCustFilter", wintypes.DWORD),
        ("nFilterIndex", wintypes.DWORD),
        ("lpstrFile", wintypes.LPWSTR),
        ("nMaxFile", wintypes.DWORD),
        ("lpstrFileTitle", wintypes.LPWSTR),
        ("nMaxFileTitle", wintypes.DWORD),
        ("lpstrInitialDir", wintypes.LPCWSTR),
        ("lpstrTitle", wintypes.LPCWSTR),
        ("Flags", wintypes.DWORD),
        ("nFileOffset", wintypes.WORD),
        ("nFileExtension", wintypes.WORD),
        ("lpstrDefExt", wintypes.LPCWSTR),
        ("lCustData", wintypes.LPARAM),
        ("lpfnHook", ctypes.c_void_p),
        ("lpTemplateName", wintypes.LPCWSTR),
        ("pvReserved", ctypes.c_void_p),
        ("dwReserved", wintypes.DWORD),
        ("FlagsEx", wintypes.DWORD),
    ]


class BROWSEINFOW(ctypes.Structure):
    _fields_ = [
        ("hwndOwner", wintypes.HWND),
        ("pidlRoot", ctypes.c_void_p),
        ("pszDisplayName", wintypes.LPWSTR),
        ("lpszTitle", wintypes.LPCWSTR),
        ("ulFlags", wintypes.UINT),
        ("lpfn", ctypes.c_void_p),
        ("lParam", wintypes.LPARAM),
        ("iImage", ctypes.c_int),
    ]


# 64 位下必须声明这些签名，否则 ctypes 默认把返回指针当 32 位 int 截断：
# SHBrowseForFolderW 返回的 PIDLIST 被截断 → 传给 SHGetPathFromIDListW 就是野指针，
# 直接 access violation（点「浏览…」选文件夹时崩溃）。
if IS_WIN:
    _comdlg32.GetOpenFileNameW.argtypes = [ctypes.POINTER(OPENFILENAMEW)]
    _comdlg32.GetOpenFileNameW.restype = wintypes.BOOL
    _shell32.SHBrowseForFolderW.argtypes = [ctypes.POINTER(BROWSEINFOW)]
    _shell32.SHBrowseForFolderW.restype = ctypes.c_void_p
    _shell32.SHGetPathFromIDListW.argtypes = [ctypes.c_void_p, wintypes.LPWSTR]
    _shell32.SHGetPathFromIDListW.restype = wintypes.BOOL
    _ole32.CoInitializeEx.argtypes = [ctypes.c_void_p, wintypes.DWORD]
    _ole32.CoInitializeEx.restype = ctypes.c_long  # HRESULT，wintypes 无此类型
    _ole32.CoTaskMemFree.argtypes = [ctypes.c_void_p]
    _ole32.CoTaskMemFree.restype = None


OFN_FILEMUSTEXIST = 0x00001000
OFN_PATHMUSTEXIST = 0x00000800
OFN_NOCHANGEDIR = 0x00000008
OFN_EXPLORER = 0x00080000
BIF_RETURNONLYFSDIRS = 0x0001
BIF_NEWDIALOGSTYLE = 0x0040
BIF_EDITBOX = 0x0010


def _co_init():
    try:
        _ole32.CoInitializeEx(None, 0x2)   # STA
    except Exception:
        pass


PACK_FILTER = ("整合包 (*.zip;*.mrpack)\0*.zip;*.mrpack\0"
               "压缩包 (*.zip)\0*.zip\0所有文件 (*.*)\0*.*\0\0")
IMAGE_FILTER = ("皮肤图片 (*.png)\0*.png\0"
                "图片 (*.png;*.jpg;*.jpeg)\0*.png;*.jpg;*.jpeg\0"
                "所有文件 (*.*)\0*.*\0\0")


def pick_file(title=None, filt=None):
    """返回选中的文件路径，取消返回空串。title / filt 可自定义"""
    if not IS_WIN:
        raise RuntimeError("当前系统不支持原生选择框，请手动输入路径")
    _co_init()
    buf = ctypes.create_unicode_buffer(1024)
    ofn = OPENFILENAMEW()
    ofn.lStructSize = ctypes.sizeof(OPENFILENAMEW)
    ofn.hwndOwner = None
    ofn.lpstrFilter = filt or PACK_FILTER
    ofn.lpstrFile = ctypes.cast(buf, wintypes.LPWSTR)
    ofn.nMaxFile = 1024
    ofn.lpstrTitle = title or "选择整合包文件"
    ofn.Flags = OFN_FILEMUSTEXIST | OFN_PATHMUSTEXIST | OFN_NOCHANGEDIR | OFN_EXPLORER
    ok = _comdlg32.GetOpenFileNameW(ctypes.byref(ofn))
    if not ok:
        return ""
    return buf.value


def pick_folder(title=None, initial=None):
    """返回选中的文件夹路径，取消返回空串。title 可自定义标题，initial 为初始目录"""
    if not IS_WIN:
        raise RuntimeError("当前系统不支持原生选择框，请手动输入路径")
    _co_init()
    name_buf = ctypes.create_unicode_buffer(512)
    bi = BROWSEINFOW()
    bi.hwndOwner = None
    bi.pszDisplayName = ctypes.cast(name_buf, wintypes.LPWSTR)
    bi.lpszTitle = title or "选择游戏目录（例如 .minecraft 文件夹或整合包文件夹）"
    bi.ulFlags = BIF_RETURNONLYFSDIRS | BIF_NEWDIALOGSTYLE | BIF_EDITBOX

    # 初始目录：靠回调函数在对话框初始化时发一次 BFFM_SETSELECTION
    holder = []
    if initial and os.path.isdir(initial):
        try:
            user32 = ctypes.WinDLL("user32", use_last_error=True)
            # 同样要声明签名：SendMessageW 的 hwnd 是 64 位，默认 c_int 会截断崩溃
            user32.SendMessageW.argtypes = [wintypes.HWND, wintypes.UINT,
                                            wintypes.WPARAM, wintypes.LPARAM]
            user32.SendMessageW.restype = wintypes.LRESULT
            BFFM_INITIALIZED = 1
            BFFM_SETSELECTION = 0x00000466
            CB = ctypes.CFUNCTYPE(ctypes.c_int, wintypes.HWND, wintypes.UINT,
                                  wintypes.LPARAM, wintypes.LPARAM)
            path_ptr = ctypes.c_wchar_p(initial)

            def _cb(hwnd, msg, lp, data):
                if msg == BFFM_INITIALIZED:
                    try:
                        user32.SendMessageW(hwnd, BFFM_SETSELECTION, 1, ctypes.cast(path_ptr, ctypes.c_void_p))
                    except Exception:
                        pass
                return 0

            cb = CB(_cb)
            holder.append(cb)          # 防止被回收
            holder.append(path_ptr)
            bi.lpfn = ctypes.cast(cb, ctypes.c_void_p)
            bi.lParam = 0
        except Exception:
            pass

    pidl = _shell32.SHBrowseForFolderW(ctypes.byref(bi))
    if not pidl:
        return ""
    try:
        path_buf = ctypes.create_unicode_buffer(1024)
        ok = _shell32.SHGetPathFromIDListW(ctypes.c_void_p(pidl), path_buf)
        return path_buf.value if ok else ""
    finally:
        try:
            _ole32.CoTaskMemFree(ctypes.c_void_p(pidl))
        except Exception:
            pass


def available():
    return IS_WIN
