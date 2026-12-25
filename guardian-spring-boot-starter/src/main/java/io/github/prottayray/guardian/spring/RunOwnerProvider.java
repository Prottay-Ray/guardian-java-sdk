package io.github.prottayray.guardian.spring;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;

/**
 * Says who sent a request, so that a run belongs to its user and a stolen cookie is worthless for anybody else. Declare
 * one bean of this type, or set {@code guardian.run.owner=authenticated-user} when the application uses Spring Security.
 *
 * <p>All services of a flow have to return the same name for the same user.
 */
@FunctionalInterface
public interface RunOwnerProvider {

    /**
     * Returns a name that no other user has and that never changes, such as the ID of the user. It is not stored and never
     * gets into a log.
     *
     * <p>Guardian asks before the handler, once for each request that belongs to a flow. When this method throws an
     * exception, an enforced flow answers with status 503. It must not read the body, because then the handler could not
     * read it any more.
     *
     * @return empty when nobody is signed in, or when the caller is another system, such as a payment provider
     */
    Optional<String> ownerOf(HttpServletRequest request);
}
