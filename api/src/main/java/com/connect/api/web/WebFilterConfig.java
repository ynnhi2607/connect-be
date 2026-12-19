package com.connect.api.web;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

@Configuration(proxyBeanMethods = false)
class WebFilterConfig {

    /** After the request id filter (so errors carry it), before Spring Session's filter (order MIN + 50). */
    @Bean
    FilterRegistrationBean<RedisUnavailableFilter> redisUnavailableFilter() {
        var registration = new FilterRegistrationBean<>(new RedisUnavailableFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        return registration;
    }
}
