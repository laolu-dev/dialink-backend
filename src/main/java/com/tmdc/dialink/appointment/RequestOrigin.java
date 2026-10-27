package com.tmdc.dialink.appointment;

import com.tmdc.dialink.web.RequestIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where a change came from, for the audit log: the request id and the client IP. Behind the
 * deployed proxy the IP comes from X-Forwarded-For ({@code forward-headers-strategy}).
 * Outside a request both are null.
 */
record RequestOrigin(String requestId, InetAddress ipAddress) {

    private static final Pattern IPV4 = Pattern.compile("(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})");

    static RequestOrigin current() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            return new RequestOrigin(null, null);
        }
        HttpServletRequest request = attributes.getRequest();
        Object requestId = request.getAttribute(RequestIdFilter.ATTRIBUTE);
        return new RequestOrigin(requestId == null ? null : requestId.toString(), ipLiteral(request.getRemoteAddr()));
    }

    /** The address if it is an IP literal, else null. Never resolves a host name. */
    static InetAddress ipLiteral(String address) {
        if (address == null) {
            return null;
        }
        Matcher ipv4 = IPV4.matcher(address);
        if (ipv4.matches()) {
            for (int group = 1; group <= 4; group++) {
                if (Integer.parseInt(ipv4.group(group)) > 255) {
                    return null;
                }
            }
        } else if (address.indexOf(':') < 0) {
            // Anything else must be IPv6: InetAddress parses a string with a colon as a literal, never via DNS.
            return null;
        }
        try {
            return InetAddress.getByName(address);
        } catch (UnknownHostException e) {
            return null;
        }
    }
}
