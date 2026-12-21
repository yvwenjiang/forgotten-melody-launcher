/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 */
package com.forgottenmelody.util;

import java.util.regex.Pattern;

/** 在日志展示、诊断摘要与导出前移除常见认证凭据。 */
public final class LogSanitizer {
    private static final Pattern BEARER = Pattern.compile("(?i)(\\bBearer\\s+)[A-Za-z0-9._~+/=-]{8,}");
    private static final Pattern KEY_VALUE = Pattern.compile(
            "(?i)(\\b(?:access_token|refresh_token|accessToken|refreshToken|client_secret|clientSecret|password|passwd|token|secret|api_key|apiKey|session)\\b\\s*[=:]\\s*[\\\"']?)[^\\s,;\\\"']+");
    private static final Pattern COMMAND_TOKEN = Pattern.compile(
            "(?i)(--(?:accessToken|refreshToken|token|password)(?:=|\\s+))[^\\s\\\"]+");

    private LogSanitizer() { }

    public static String sanitize(String input) {
        if (input == null || input.isEmpty()) return input == null ? "" : input;
        String safe = BEARER.matcher(input).replaceAll("$1[REDACTED]");
        safe = KEY_VALUE.matcher(safe).replaceAll("$1[REDACTED]");
        safe = COMMAND_TOKEN.matcher(safe).replaceAll("$1[REDACTED]");
        return safe;
    }
}
