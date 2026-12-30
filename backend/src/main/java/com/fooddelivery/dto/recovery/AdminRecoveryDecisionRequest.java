package com.fooddelivery.dto.recovery;

import jakarta.validation.constraints.Size;

public record AdminRecoveryDecisionRequest(@Size(max=2000) String reason) { }
