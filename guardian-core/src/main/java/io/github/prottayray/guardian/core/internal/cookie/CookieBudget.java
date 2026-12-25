package io.github.prottayray.guardian.core.internal.cookie;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps the headers of the next request small enough. A web server refuses a request with too many headers before
 * Guardian or the application can do something about it, so the user could not reach the application any more.
 */
final class CookieBudget {

    private static final Logger LOG = LoggerFactory.getLogger(CookieBudget.class);
    private static final int SEPARATORS = "=; ".length();

    private final CookieSettings settings;
    private final long sizeOfOtherHeaders;
    // The cookies of Guardian that the browser will have after this response.
    private final Map<String, String> cookies;
    private final Map<String, CookieChange> changes = new LinkedHashMap<>();

    private CookieBudget(CookieSettings settings, RequestCookies request) {
        this.settings = settings;
        this.cookies = new HashMap<>(request.guardianCookies());
        this.sizeOfOtherHeaders = request.headersSize() - sizeOfAll();
    }

    /** Returns the changes that the response can make, with more removals if they are needed. */
    static List<CookieChange> fit(CookieSettings settings, RequestCookies request, List<CookieChange> wanted) {
        CookieBudget budget = new CookieBudget(settings, request);
        wanted.forEach(budget::apply);
        List<CookieChange> added =
                wanted.stream().filter(change -> !change.isRemoval()).toList();
        if (!added.isEmpty()) {
            budget.removeOldCookies(added);
            budget.removeNewCookies(added);
        }
        return new ArrayList<>(budget.changes.values());
    }

    private void apply(CookieChange change) {
        if (change.isRemoval()) {
            cookies.remove(change.name());
        } else {
            cookies.put(change.name(), change.value());
        }
        changes.put(change.name(), change);
    }

    private void removeOldCookies(List<CookieChange> added) {
        List<String> names = added.stream().map(CookieChange::name).toList();
        List<String> removed = new ArrayList<>();
        while (isTooLarge()) {
            String largest = cookies.keySet().stream()
                    .filter(name -> !names.contains(name))
                    .max(Comparator.comparingInt(name -> cookies.get(name).length()))
                    .orElse(null);
            if (largest == null) {
                break;
            }
            apply(CookieChange.remove(largest));
            removed.add(largest);
        }
        if (!removed.isEmpty()) {
            LOG.warn(
                    "Removed the cookies {} to make room for {}. The user has to start these flows again. Keep less"
                            + " context in flows that share a browser",
                    removed,
                    names);
        }
    }

    private void removeNewCookies(List<CookieChange> added) {
        List<CookieChange> largestFirst = added.stream()
                .sorted(Comparator.comparingInt(
                                (CookieChange change) -> change.value().length())
                        .reversed())
                .toList();
        for (CookieChange change : largestFirst) {
            if (!isTooLarge()) {
                return;
            }
            LOG.error(
                    "The cookie {} with {} characters was not set, so the user has to start the flow again. The next"
                            + " request would have about {} characters of headers, and {} of them would be cookies of"
                            + " Guardian. The limits are {} and {}. Keep less context, or make the cookies of the"
                            + " application smaller. When the web server accepts longer headers, raise"
                            + " guardian.cookie.max-request-headers-size",
                    change.name(),
                    change.value().length(),
                    sizeOfOtherHeaders + sizeOfAll(),
                    sizeOfAll(),
                    settings.maxRequestHeadersSize(),
                    settings.maxTotalSize());
            apply(CookieChange.remove(change.name()));
        }
    }

    private boolean isTooLarge() {
        long size = sizeOfAll();
        return size > settings.maxTotalSize() || sizeOfOtherHeaders + size > settings.maxRequestHeadersSize();
    }

    private long sizeOfAll() {
        return cookies.entrySet().stream()
                .mapToLong(
                        cookie -> cookie.getKey().length() + cookie.getValue().length() + SEPARATORS)
                .sum();
    }
}
