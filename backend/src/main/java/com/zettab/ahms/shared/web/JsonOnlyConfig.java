package com.zettab.ahms.shared.web;

import java.util.List;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * The API speaks JSON only. JasperReports (AHMS-146) brings an XML library onto the class path, which would otherwise
 * let every endpoint read and write XML.
 */
@Configuration
class JsonOnlyConfig implements WebMvcConfigurer {

    @Override
    @SuppressWarnings("removal")   // the replacement builder can add an XML converter but not take one away
    public void extendMessageConverters(List<HttpMessageConverter<?>> converters) {
        converters.removeIf(converter -> converter.getSupportedMediaTypes().stream()
            .anyMatch(type -> type.getSubtype().endsWith("xml")));
    }
}
