package com.tmdc.dialink.appointment;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RequestOriginTest {

    @Test
    void ipLiteralsAreParsed() {
        assertThat(RequestOrigin.ipLiteral("203.0.113.7").getHostAddress()).isEqualTo("203.0.113.7");
        assertThat(RequestOrigin.ipLiteral("2001:db8::1").getHostAddress()).isEqualTo("2001:db8:0:0:0:0:0:1");
    }

    @Test
    void anythingElseIsDroppedWithoutADnsLookup() {
        assertThat(RequestOrigin.ipLiteral(null)).isNull();
        assertThat(RequestOrigin.ipLiteral("example.com")).isNull();
        assertThat(RequestOrigin.ipLiteral("999.1.1.1")).isNull();
        assertThat(RequestOrigin.ipLiteral("1.2.3")).isNull();
        assertThat(RequestOrigin.ipLiteral(":::bad:::")).isNull();
        assertThat(RequestOrigin.ipLiteral("1.2.3.4'); drop table users; --")).isNull();
    }
}
