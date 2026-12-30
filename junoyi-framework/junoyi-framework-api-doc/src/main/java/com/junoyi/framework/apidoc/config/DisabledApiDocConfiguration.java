package com.junoyi.framework.apidoc.config;

import jakarta.servlet.Filter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** 文档关闭时连同 Springdoc/Knife4j 的静态入口一并拒绝。 */
@Configuration
@ConditionalOnProperty(prefix = "junoyi.api-doc", name = "enable", havingValue = "false")
public class DisabledApiDocConfiguration {

    @Bean
    public FilterRegistrationBean<Filter> disabledApiDocFilter() {
        FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>();
        registration.setFilter((request, response, chain) -> ((jakarta.servlet.http.HttpServletResponse) response).sendError(404));
        registration.addUrlPatterns("/v3/api-docs", "/v3/api-docs/*", "/swagger-ui.html",
                "/swagger-ui/*", "/swagger-resources/*", "/doc.html", "/webjars/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }
}
