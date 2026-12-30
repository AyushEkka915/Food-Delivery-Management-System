package com.fooddelivery.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fooddelivery.dto.common.ApiResponse;
import com.fooddelivery.dto.common.PageResponse;
import com.fooddelivery.dto.menu.PublicMenuItemResponse;
import com.fooddelivery.dto.restaurant.PublicRestaurantSummaryResponse;
import com.fooddelivery.dto.restaurant.RestaurantCatalogQuery;
import com.fooddelivery.service.restaurant.PublicRestaurantCatalogService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/restaurants")
public class PublicRestaurantCatalogController {
    private final PublicRestaurantCatalogService catalogService;

    public PublicRestaurantCatalogController(PublicRestaurantCatalogService catalogService) {
        this.catalogService = catalogService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<PageResponse<PublicRestaurantSummaryResponse>>> browse(
            @Valid @ModelAttribute RestaurantCatalogQuery query) {
        return ResponseEntity.ok(ApiResponse.ok("Restaurants retrieved successfully",
                catalogService.browse(query)));
    }

    @GetMapping("/{restaurantId}/menu")
    public ResponseEntity<ApiResponse<PageResponse<PublicMenuItemResponse>>> menu(
            @PathVariable Long restaurantId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size) {
        return ResponseEntity.ok(ApiResponse.ok("Restaurant menu retrieved successfully",
                catalogService.menu(restaurantId, page, size)));
    }
}
