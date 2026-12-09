package com.realtime_monitoring_dashboard.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AgentRegistrationDTO {
    private Long id;
    private String name;

    @ToString.Exclude
    private String deviceToken;
}
