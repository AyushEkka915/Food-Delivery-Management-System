package com.fooddelivery.service.restaurant;

import com.fooddelivery.dto.common.PageResponse;
import com.fooddelivery.dto.menu.PublicMenuItemResponse;
import com.fooddelivery.dto.restaurant.PublicRestaurantSummaryResponse;
import com.fooddelivery.dto.restaurant.RestaurantCatalogQuery;
import com.fooddelivery.entity.FoodItem;
import com.fooddelivery.entity.Restaurant;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.FoodItemRepository;
import com.fooddelivery.repository.RestaurantRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PublicRestaurantCatalogService {
    private final RestaurantRepository restaurantRepository;
    private final FoodItemRepository foodItemRepository;

    public PublicRestaurantCatalogService(RestaurantRepository restaurantRepository,
            FoodItemRepository foodItemRepository) {
        this.restaurantRepository = restaurantRepository;
        this.foodItemRepository = foodItemRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<PublicRestaurantSummaryResponse> browse(RestaurantCatalogQuery query) {
        Page<Restaurant> page = restaurantRepository.searchApproved(query);
        return PageResponse.from(page.map(this::summary));
    }

    @Transactional(readOnly = true)
    public PageResponse<PublicMenuItemResponse> menu(Long restaurantId, int page, int size) {
        if (restaurantId == null || restaurantId <= 0 || page < 0 || size < 1 || size > 100) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CATALOG_QUERY",
                    "Restaurant ID must be positive and page size must be between 1 and 100");
        }
        if (restaurantRepository.findApprovedById(restaurantId).isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "RESTAURANT_NOT_FOUND", "Approved restaurant was not found");
        }
        return PageResponse.from(foodItemRepository
                .findPublicOrderableMenuByRestaurantId(restaurantId, PageRequest.of(page, size))
                .map(this::menuItem));
    }

    private PublicRestaurantSummaryResponse summary(Restaurant restaurant) {
        return new PublicRestaurantSummaryResponse(restaurant.getId(), restaurant.getName(), restaurant.getCuisine(),
                restaurant.getDescription(), restaurant.getCity(),
                restaurant.getLocation() == null ? null : restaurant.getLocation().getName(),
                restaurant.getRatingAverage(), restaurant.getRatingCount() == null ? 0 : restaurant.getRatingCount());
    }

    private PublicMenuItemResponse menuItem(FoodItem item) {
        return new PublicMenuItemResponse(item.getId(), item.getName(), item.getDescription(), item.getPrice(),
                item.isVegetarian(), item.getPreparationTimeMinutes(),
                item.getCategory() == null ? null : item.getCategory().getName(), item.getImageUrl());
    }
}
