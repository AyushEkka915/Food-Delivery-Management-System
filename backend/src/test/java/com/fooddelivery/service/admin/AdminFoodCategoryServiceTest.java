package com.fooddelivery.service.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fooddelivery.dto.menu.FoodCategoryCreateRequest;
import com.fooddelivery.entity.FoodCategory;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.FoodCategoryRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AdminFoodCategoryServiceTest {
    @Mock private FoodCategoryRepository repository;

    @Test
    void createsTrimmedCategoryWithDisplayOrder() {
        when(repository.existsByNameIgnoreCase("Starters")).thenReturn(false);
        when(repository.saveAndFlush(any(FoodCategory.class))).thenAnswer(call -> call.getArgument(0));

        var response = new AdminFoodCategoryService(repository)
                .create(new FoodCategoryCreateRequest(" Starters ", 2));

        assertEquals("Starters", response.name());
        assertEquals(2, response.displayOrder());
        verify(repository).saveAndFlush(any(FoodCategory.class));
    }

    @Test
    void rejectsDuplicateCategoryWithoutSaving() {
        when(repository.existsByNameIgnoreCase("Starters")).thenReturn(true);

        ApiException error = assertThrows(ApiException.class, () -> new AdminFoodCategoryService(repository)
                .create(new FoodCategoryCreateRequest("Starters", 2)));

        assertEquals("FOOD_CATEGORY_ALREADY_EXISTS", error.getCode());
        verify(repository, never()).saveAndFlush(any());
    }
}
