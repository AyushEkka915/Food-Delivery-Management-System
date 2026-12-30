package com.fooddelivery.config;

import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class FoodImageResourceConfiguration implements WebMvcConfigurer {
    private final Path storageRoot;

    public FoodImageResourceConfiguration(
            @Value("${mealista.uploads.food-images-directory:./uploads/food-images}") String storageDirectory) {
        storageRoot = Path.of(storageDirectory).toAbsolutePath().normalize();
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String location = storageRoot.toUri().toString();
        if (!location.endsWith("/")) location += "/";
        registry.addResourceHandler("/uploads/food/**")
                .addResourceLocations(location)
                .setCachePeriod(3600);
    }
}
