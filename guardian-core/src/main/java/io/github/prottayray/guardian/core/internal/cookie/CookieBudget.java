package io.github.prottayray.guardian.core.internal.cookie;

import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

/*
 * Keeps the headers of the next request small enough. A web server refuses a request with too many headers before
 * Guardian or the application can do something about it, so the user could not reach the application any more.
 */
final class CookieBudget {

    private static final Logger LOG = LoggerFactory.getLogger(CookieBudget.class);
    private static final int SEPARATORS = "=; ".length();

    private final CookieSettings settings;
    private final LimitedLog log;
    private final long sizeOfOtherHeaders;
    // The cookies of Guardian that the browser will have after this response.
    private final Map<String, String> cookies;
    private final Map<String, CookieChange> changes = new LinkedHashMap<>();

    private CookieBudget(CookieSettings settings, RequestCookies request, LimitedLog log) {
        this.settings = settings;
        this.log = log;
        this.cookies = new HashMap<>(request.guardianCookies());
        this.sizeOfOtherHeaders = request.headersSize() - sizeOfAll();
    }

    // Returns the wanted changes, with more removals if they are needed.
    static List<CookieChange> fit(
            CookieSettings settings, RequestCookies request, List<CookieChange> wanted, LimitedLog log) {
        CookieBudget budget = new CookieBudget(settings, request, log);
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
            String largest = cookies.entrySet().stream()
                    .filter(cookie -> !names.contains(cookie.getKey()))
                    .max(Comparator.comparingInt(cookie -> cookie.getValue().length()))
                    .map(Map.Entry::getKey)
                    .orElse(null);
            if (largest == null) {
                break;
            }
            apply(CookieChange.remove(largest));
            removed.add(largest);
        }
        if (!removed.isEmpty()) {
            String reason = " to make room for " + names + ". The user has to start these flows again. Keep less"
                    + " context in flows that share a browser";
            // A client can send cookies with any name.
            log.write(LOG, Level.WARN, "Removed cookies" + reason, "Removed the cookies " + removed + reason);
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
            String advice = ". Keep less context, or make the cookies of the application smaller. When the web server"
                    + " accepts longer headers, raise guardian.cookie.max-request-headers-size";
            String cookie = "The cookie " + change.name();
            String result = " was not set, so the user has to start the flow again";
            log.write(
                    LOG,
                    Level.ERROR,
                    cookie + result + advice,
                    cookie + " with " + change.value().length() + " characters" + result
                            + ". The next request would have about " + (sizeOfOtherHeaders + sizeOfAll())
                            + " characters of headers, and " + sizeOfAll()
                            + " of them would be cookies of Guardian. The limits are "
                            + settings.maxRequestHeadersSize() + " and " + settings.maxTotalSize() + advice);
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
