package com.fooddelivery.dto.delivery;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotEmpty;
import java.util.List;
import java.util.ArrayList;
import java.util.Collections;
import com.fooddelivery.entity.DeliveryFailureClassification;

/** Reason supplied by the assigned delivery partner when delivery cannot be completed. */
public record DeliveryFailureRequest(
        @NotBlank(message = "Failure reason is required")
        @Size(max = 255, message = "Failure reason must be at most 255 characters")
        String reason,
        @NotNull(message = "Failure classification is required") DeliveryFailureClassification classification,
        @Size(max = 2000) String operationalNote,
        @NotNull @NotEmpty @Valid @Size(max = 20) List<DeliveryContactAttemptRequest> contactAttempts) {
    /** Source compatibility for internal callers; API requests must provide classification. */
    public DeliveryFailureRequest(String reason) {
        this(reason, DeliveryFailureClassification.OTHER, null, List.of());
    }
    public DeliveryFailureRequest {
        contactAttempts = contactAttempts == null ? List.of()
                : Collections.unmodifiableList(new ArrayList<>(contactAttempts));
    }
}
