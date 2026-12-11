package com.nova.todomanager.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * One step inside a task create/update payload, or the body of the
 * step add/edit endpoints. {@code time} is "HH:mm" (24-hour) or null.
 * {@code id} is set when editing an existing step so its checked
 * state survives the edit; null means a brand-new step.
 */
public record StepRequest(
        Long id,

        @NotBlank(message = "Step title is required")
        @Size(max = 200, message = "Step title must be at most 200 characters")
        String title,

        @Size(max = 5, message = "Step time must look like 05:30")
        String time,

        Boolean done
) {
}
