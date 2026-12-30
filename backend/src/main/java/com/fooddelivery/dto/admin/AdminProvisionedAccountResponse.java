package com.fooddelivery.dto.admin;

public record AdminProvisionedAccountResponse(
        Long userId,
        String role,
        String accountStatus,
        Long profileId,
        String profileStatus) { }
