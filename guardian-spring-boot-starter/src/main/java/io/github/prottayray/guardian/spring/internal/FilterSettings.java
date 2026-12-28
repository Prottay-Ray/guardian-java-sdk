package io.github.prottayray.guardian.spring.internal;

import io.github.prottayray.guardian.core.internal.cookie.CookieSettings;

public record FilterSettings(CookieSettings cookies, BodyLimits limits, Callers callers) {}
