package com.fooddelivery.service.admin;

import com.fooddelivery.dto.menu.FoodCategoryCreateRequest;
import com.fooddelivery.dto.menu.FoodCategoryResponse;
import com.fooddelivery.entity.FoodCategory;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.mapper.FoodCategoryMapper;
import com.fooddelivery.repository.FoodCategoryRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminFoodCategoryService {
    private final FoodCategoryRepository repository;

    public AdminFoodCategoryService(FoodCategoryRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public FoodCategoryResponse create(FoodCategoryCreateRequest request) {
        String name = request.name().trim();
        if (name.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FOOD_CATEGORY", "Category name is required");
        }
        if (repository.existsByNameIgnoreCase(name)) throw duplicate();
        try {
            return FoodCategoryMapper.toResponse(repository.saveAndFlush(
                    FoodCategory.create(name, request.displayOrder())));
        } catch (DataIntegrityViolationException exception) {
            throw duplicate();
        }
    }

    private static ApiException duplicate() {
        return new ApiException(HttpStatus.CONFLICT, "FOOD_CATEGORY_ALREADY_EXISTS",
                "A food category with this name already exists");
    }
}
