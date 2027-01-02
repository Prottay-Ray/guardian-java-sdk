/**
 * What an application uses of Guardian. Most applications need only
 * {@link io.github.prottayray.guardian.spring.FlowContext}.
 *
 * <p>Guardian checks the order of requests by itself as soon as the starter and its properties are there. People describe
 * the flows in the console, so there is nothing to call and nothing to annotate. Begin here when you want more:
 *
 * <ul>
 *   <li>To pass a value such as a booking ID to a later request, inject
 *       {@link io.github.prottayray.guardian.spring.FlowContext}.
 *   <li>To answer blocked requests in your own way, declare a bean of
 *       {@link io.github.prottayray.guardian.spring.BlockedRequestHandler}.
 *   <li>To hear about refused requests, declare a bean of
 *       {@link io.github.prottayray.guardian.spring.FlowRefusalListener}.
 *   <li>To let a run belong to its user, declare a bean of
 *       {@link io.github.prottayray.guardian.spring.RunOwnerProvider}, or set
 *       {@code guardian.run.owner=authenticated-user} with Spring Security.
 * </ul>
 *
 * <p>Nothing here is ever null, unless it says {@code @Nullable}. Packages called {@code internal} are not for
 * applications, and can change in every version.
 *
 * @see <a href="https://github.com/Prottay-Ray/guardian/tree/main/docs/java-sdk">The documents of the SDK</a>
 */
@NullMarked
package io.github.prottayray.guardian.spring;

import org.jspecify.annotations.NullMarked;
