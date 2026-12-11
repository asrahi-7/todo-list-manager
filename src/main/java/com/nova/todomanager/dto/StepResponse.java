package com.nova.todomanager.dto;

import com.nova.todomanager.model.Step;

import java.time.format.DateTimeFormatter;

/** One step as sent to the browser. Time is "HH:mm" or null. */
public record StepResponse(
        Long id,
        String title,
        String time,
        boolean done
) {
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");

    public static StepResponse from(Step step) {
        return new StepResponse(
                step.getId(),
                step.getTitle(),
                step.getTimeOfDay() == null ? null : step.getTimeOfDay().format(TIME_FORMAT),
                step.isDone());
    }
}
