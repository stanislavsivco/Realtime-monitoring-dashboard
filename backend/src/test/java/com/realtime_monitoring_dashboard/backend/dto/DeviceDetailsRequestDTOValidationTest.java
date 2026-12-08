package com.realtime_monitoring_dashboard.backend.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

class DeviceDetailsRequestDTOValidationTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    private static DeviceDetailsRequestDTO minimal() {
        return DeviceDetailsRequestDTO.builder()
                .deviceId(1L)
                .osName("Linux")
                .cpuLogicalCores(4)
                .ramTotalBytes(8_589_934_592L)
                .disks(List.of())
                .bootTime(Instant.parse("2026-12-01T08:00:00Z"))
                .build();
    }

    private static List<String> invalidFields(DeviceDetailsRequestDTO dto) {
        return validator.validate(dto).stream()
                .map(ConstraintViolation::getPropertyPath)
                .map(Object::toString)
                .toList();
    }

    @Test
    void requiredFieldsAreEnough() {
        assertThat(validator.validate(minimal())).isEmpty();
    }

    @Test
    void fullyPopulatedRequestIsValid() {
        DeviceDetailsRequestDTO dto = minimal();
        dto.setOsRelease("6.8.0");
        dto.setOsVersion("#1 SMP PREEMPT_DYNAMIC");
        dto.setArchitecture("x86_64");
        dto.setCpuPhysicalCores(2);
        dto.setDisks(List.of(new DiskInfoDTO("/", 100L), new DiskInfoDTO("/home", 0L)));
        dto.setIpAddress("10.0.0.5");
        dto.setAgentVersion("1.1.0");
        dto.setPythonVersion("3.12.3");

        assertThat(validator.validate(dto)).isEmpty();
    }

    @Test
    void ipv6AddressIsAccepted() {
        DeviceDetailsRequestDTO dto = minimal();
        dto.setIpAddress("fe80::1c2b:3aff:fe4d:5e6f");

        assertThat(validator.validate(dto)).isEmpty();
    }

    @Test
    void missingRequiredFieldsAreRejected() {
        DeviceDetailsRequestDTO dto = new DeviceDetailsRequestDTO();

        assertThat(invalidFields(dto)).containsExactlyInAnyOrder(
                "deviceId", "osName", "cpuLogicalCores", "ramTotalBytes", "disks", "bootTime");
    }

    @Test
    void blankOsNameIsRejected() {
        DeviceDetailsRequestDTO dto = minimal();
        dto.setOsName("   ");

        assertThat(invalidFields(dto)).containsExactly("osName");
    }

    @Test
    void zeroOrNegativeNumbersAreRejected() {
        DeviceDetailsRequestDTO dto = minimal();
        dto.setDeviceId(0L);
        dto.setCpuLogicalCores(0);
        dto.setCpuPhysicalCores(-1);
        dto.setRamTotalBytes(-5L);

        assertThat(invalidFields(dto)).containsExactlyInAnyOrder(
                "deviceId", "cpuLogicalCores", "cpuPhysicalCores", "ramTotalBytes");
    }

    @Test
    void absurdCoreCountIsRejected() {
        DeviceDetailsRequestDTO dto = minimal();
        dto.setCpuLogicalCores(100_000);

        assertThat(invalidFields(dto)).containsExactly("cpuLogicalCores");
    }

    @Test
    void textLongerThanColumnIsRejected() {
        DeviceDetailsRequestDTO dto = minimal();
        dto.setOsName("x".repeat(101));
        dto.setOsVersion("x".repeat(256));
        dto.setArchitecture("x".repeat(51));
        dto.setAgentVersion("x".repeat(33));

        assertThat(invalidFields(dto)).containsExactlyInAnyOrder("osName", "osVersion", "architecture", "agentVersion");
    }

    @Test
    void ipAddressWithOtherCharactersIsRejected() {
        DeviceDetailsRequestDTO dto = minimal();
        dto.setIpAddress("10.0.0.5; DROP TABLE devices");

        assertThat(invalidFields(dto)).containsExactly("ipAddress");
    }

    @Test
    void invalidDiskInsideTheListIsRejected() {
        DeviceDetailsRequestDTO dto = minimal();
        dto.setDisks(List.of(new DiskInfoDTO("", 100L), new DiskInfoDTO("/", -1L)));

        assertThat(invalidFields(dto)).containsExactlyInAnyOrder("disks[0].mountpoint", "disks[1].totalBytes");
    }

    @Test
    void nullDiskInsideTheListIsRejected() {
        DeviceDetailsRequestDTO dto = minimal();
        List<DiskInfoDTO> disks = new ArrayList<>();
        disks.add(null);
        dto.setDisks(disks);

        assertThat(invalidFields(dto)).containsExactly("disks[0].<list element>");
    }

    @Test
    void moreThan64DisksAreRejected() {
        DeviceDetailsRequestDTO dto = minimal();
        dto.setDisks(Collections.nCopies(65, new DiskInfoDTO("/", 1L)));

        assertThat(invalidFields(dto)).containsExactly("disks");
    }
}
