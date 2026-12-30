package com.fooddelivery.controller;

import com.fooddelivery.dto.common.ApiResponse;
import com.fooddelivery.dto.menu.FoodCategoryCreateRequest;
import com.fooddelivery.dto.menu.FoodCategoryResponse;
import com.fooddelivery.service.admin.AdminFoodCategoryService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/food-categories")
@PreAuthorize("hasRole('ADMIN')")
public class AdminFoodCategoryController {
    private final AdminFoodCategoryService service;

    public AdminFoodCategoryController(AdminFoodCategoryService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<ApiResponse<FoodCategoryResponse>> create(
            @Valid @RequestBody FoodCategoryCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Food category created", service.create(request)));
    }
}
