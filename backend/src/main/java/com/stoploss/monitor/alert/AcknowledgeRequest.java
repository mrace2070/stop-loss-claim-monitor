package com.stoploss.monitor.alert;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AcknowledgeRequest(
        @NotBlank @Size(max = 2000) String note) {
}
