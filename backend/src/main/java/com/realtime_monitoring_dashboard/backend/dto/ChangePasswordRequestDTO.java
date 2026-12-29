package com.realtime_monitoring_dashboard.backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ChangePasswordRequestDTO {

    @ToString.Exclude
    @NotBlank
    @Size(max = 72)
    private String currentPassword;

    @ToString.Exclude
    @NotBlank
    @Size(min = 8, max = 72)
    private String newPassword;
}
