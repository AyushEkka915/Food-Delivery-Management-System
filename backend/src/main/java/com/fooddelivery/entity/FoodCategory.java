package com.fooddelivery.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.Objects;

@Entity
@Table(name = "food_categories")
public class FoodCategory {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(nullable = false, unique = true, length = 60) private String name;
    @Column(name = "display_order", nullable = false) private Integer displayOrder;
    protected FoodCategory() { }
    public static FoodCategory create(String name, Integer displayOrder) {
        FoodCategory category = new FoodCategory();
        category.name = Objects.requireNonNull(name, "name is required").trim();
        category.displayOrder = Objects.requireNonNull(displayOrder, "displayOrder is required");
        if (category.name.isBlank() || category.name.length() > 60 || displayOrder < 0) {
            throw new IllegalArgumentException("Food category fields are invalid");
        }
        return category;
    }
    public Long getId() { return id; }
    public String getName() { return name; }
    public Integer getDisplayOrder() { return displayOrder; }
}
