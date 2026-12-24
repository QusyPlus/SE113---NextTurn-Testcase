package com.nextturn.lab4;

import com.fasterxml.jackson.databind.JsonNode;
import com.nextturn.entity.CentralAllowedDomain;
import com.nextturn.entity.CentralTenant;
import com.nextturn.entity.CentralTenantQuota;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantSettings;
import com.nextturn.entity.TenantStaff;
import com.nextturn.entity.TenantStaffServiceAssignment;
import com.nextturn.enums.ServiceStatus;
import com.nextturn.enums.StaffRole;
import com.nextturn.enums.StaffStatus;
import com.nextturn.enums.TenantStatus;
import com.nextturn.integration.BaseIntegrationTest;
import com.nextturn.repository.auth.CentralAllowedDomainRepository;
import com.nextturn.repository.auth.CentralUserRepository;
import com.nextturn.service.notification.EmailService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.Mockito.when;

/**
 * Hạ tầng dùng chung cho Lab 4 – thực thi test hộp đen ở mức API trên hệ thống thật
 * (Spring Boot đầy đủ + MySQL 8.4 + Valkey 8.0 qua Testcontainers, kế thừa {@link BaseIntegrationTest}).
 * Repo NextTurn (backend), branch main, commit 5a9c615.
 * <p>
 * Keycloak không chạy thật: {@code KeycloakTokenService} và {@code JwtDecoder} là mock của lớp cha; bearer token
 * theo vai trò được dựng bằng {@link #bearer(String, String, String, String)}. {@link EmailService} được thay bằng mock
 * để kiểm tra việc gửi thư (môi trường test không có máy chủ SMTP).
 */
public abstract class Lab4SystemTestSupport extends BaseIntegrationTest {

    protected static final String PK_ALPHA = "pk-alpha";
    protected static final String BV_TAM_DUC = "bv-tam-duc";
    protected static final String PK_SUSPENDED = "pk-suspended";

    @MockitoBean
    protected EmailService emailService;

    @Autowired
    protected CentralAllowedDomainRepository allowedDomainRepository;

    @Autowired
    protected CentralUserRepository centralUserRepository;

    // =====================================================================
    // Bearer token theo vai trò
    // =====================================================================

    /** Dựng bearer token Keycloak giả lập; tenantCode = null cho superadmin. */
    protected String bearer(String role, String subject, String email, String tenantCode) {
        String rawToken = "lab4-jwt-" + UUID.randomUUID();
        Jwt.Builder builder = Jwt.withTokenValue(rawToken)
                .header("alg", "RS256")
                .issuer("http://localhost:8180/realms/nextturn")
                .subject(subject)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .claim("azp", "nextturn-backend")
                .claim("email", email)
                .claim("scope", "openid organization")
                .claim("resource_access", Map.of("nextturn-backend", Map.of("roles", List.of(role))));
        if (tenantCode != null) {
            builder.claim("tenant_code", tenantCode);
        }
        Jwt jwt = builder.build();
        when(jwtDecoder.decode(rawToken)).thenReturn(jwt);
        return "Bearer " + rawToken;
    }

    protected String superAdmin() {
        return bearer("SUPERADMIN", "sa-sub-" + UUID.randomUUID(), "sa@nextturn.vn", null);
    }

    protected String tenantAdmin(String tenantCode) {
        return bearer("TENANT_ADMIN", "admin-sub-" + UUID.randomUUID(), "admin@" + tenantCode + ".vn", tenantCode);
    }

    protected String counterStaff(String tenantCode) {
        return bearer("COUNTER_STAFF", "counter-sub-" + UUID.randomUUID(), "quay@" + tenantCode + ".vn", tenantCode);
    }

    // =====================================================================
    // Dữ liệu nền
    // =====================================================================

    protected CentralTenant seedTenant(String code, String name, TenantStatus status, int maxStaffs) {
        if (status == TenantStatus.ACTIVE) {
            ensureTenantSchemaProvisioned(code);
        }
        CentralTenant tenant = centralTenantRepository.save(CentralTenant.builder()
                .id(UUID.randomUUID().toString())
                .tenantCode(code)
                .tenantName(name)
                .adminEmail("admin@" + code + ".vn")
                .phoneNumber("0281234567")
                .status(status)
                .isDeleted(false)
                .organisationId("org-" + code)
                .widgetApiKey("nt_pub_" + code.replace("-", ""))
                .widgetSecretKey("nt_sec_" + code.replace("-", "") + "_secret")
                .build());
        quotaRepository.save(CentralTenantQuota.builder()
                .id(UUID.randomUUID().toString())
                .tenantId(tenant.getId())
                .maxStaffs(maxStaffs)
                .dailyTicketQuota(200)
                .maxServices(20)
                .maxAppointments(500)
                .build());
        return tenant;
    }

    protected void seedAllowedDomain(CentralTenant tenant, String domain) {
        allowedDomainRepository.save(CentralAllowedDomain.builder()
                .id(UUID.randomUUID().toString())
                .tenantId(tenant.getId())
                .domainName(domain)
                .createdAt(LocalDateTime.now())
                .build());
    }

    protected void seedSettings(String code, int minLeadHours, int maxAdvanceDays, int cancelHours) {
        executeInTenant(code, () -> settingsRepository.save(TenantSettings.builder()
                .id(UUID.randomUUID().toString())
                .minLeadTimeHours(minLeadHours)
                .maxAdvanceBookingDays(maxAdvanceDays)
                .cancellationDeadlineHours(cancelHours)
                .build()));
    }

    protected TenantService seedService(String code, String serviceCode, String name, int duration, long price, ServiceStatus status) {
        return executeInTenant(code, () -> serviceRepository.save(TenantService.builder()
                .id(UUID.randomUUID().toString())
                .serviceCode(serviceCode)
                .serviceName(name)
                .standardDuration(duration)
                .price(BigDecimal.valueOf(price))
                .status(status)
                .isDeleted(false)
                .build()));
    }

    protected TenantStaff seedStaff(String code, String staffCode, String fullName, String email, String phone,
                                    StaffRole role, StaffStatus status, String keycloakUserId) {
        return executeInTenant(code, () -> staffRepository.save(TenantStaff.builder()
                .id(UUID.randomUUID().toString())
                .staffCode(staffCode)
                .keycloakUserId(keycloakUserId)
                .fullName(fullName)
                .email(email)
                .phoneNumber(phone)
                .role(role)
                .status(status)
                .isDeleted(false)
                .build()));
    }

    protected void assign(String code, TenantStaff staff, TenantService service) {
        executeInTenant(code, () -> staffServiceRepository.save(TenantStaffServiceAssignment.builder()
                .id(UUID.randomUUID().toString())
                .staff(staff)
                .service(service)
                .build()));
    }

    // =====================================================================
    // Gọi API
    // =====================================================================

    protected MvcResult call(HttpMethod method, String url, String auth, String tenantHeader, Object body) throws Exception {
        MockHttpServletRequestBuilder req = MockMvcRequestBuilders.request(method, url);
        if (auth != null) {
            req.header("Authorization", auth);
        }
        if (tenantHeader != null) {
            req.header("X-Tenant-Code", tenantHeader);
        }
        if (body != null) {
            req.contentType(MediaType.APPLICATION_JSON)
                    .content(body instanceof String s ? s : objectMapper.writeValueAsString(body));
        }
        return mockMvc.perform(req).andReturn();
    }

    protected MvcResult get(String url, String auth, String tenantHeader) throws Exception {
        return call(HttpMethod.GET, url, auth, tenantHeader, null);
    }

    protected MvcResult post(String url, String auth, String tenantHeader, Object body) throws Exception {
        return call(HttpMethod.POST, url, auth, tenantHeader, body);
    }

    protected MvcResult put(String url, String auth, String tenantHeader, Object body) throws Exception {
        return call(HttpMethod.PUT, url, auth, tenantHeader, body);
    }

    protected MvcResult delete(String url, String auth, String tenantHeader) throws Exception {
        return call(HttpMethod.DELETE, url, auth, tenantHeader, null);
    }

    protected JsonNode json(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        return body == null || body.isBlank() ? objectMapper.createObjectNode() : objectMapper.readTree(body);
    }

    protected JsonNode data(MvcResult result) throws Exception {
        return json(result).path("data");
    }

    protected int status(MvcResult result) {
        return result.getResponse().getStatus();
    }

    protected String errorCode(MvcResult result) throws Exception {
        return json(result).path("errorCode").asText(null);
    }

    protected String message(MvcResult result) throws Exception {
        return json(result).path("message").asText("");
    }

    /** Mô tả ngắn phản hồi để đưa vào thông điệp assert. */
    protected String describe(MvcResult result) throws Exception {
        return "HTTP " + status(result) + " " + result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    protected static Map<String, Object> map(Object... keyValues) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            m.put((String) keyValues[i], keyValues[i + 1]);
        }
        return m;
    }

    // =====================================================================
    // Luồng ca trực / giữ chỗ / đặt hẹn
    // =====================================================================

    protected MvcResult createShift(String adminAuth, String staffId, String serviceId, LocalDate date, String start, String end) throws Exception {
        return post("/api/v1/calendar/shifts", adminAuth, null, map(
                "staffId", staffId,
                "serviceId", serviceId,
                "workDate", date.toString(),
                "shiftStart", start,
                "shiftEnd", end));
    }

    /** Danh sách mọi khung giờ (kể cả HOLDING/BOOKED) của dịch vụ trong ngày, nhìn từ trang quản trị. */
    protected JsonNode adminSlots(String adminAuth, String serviceId, LocalDate date) throws Exception {
        return data(get("/api/v1/calendar/slots?serviceId=" + serviceId + "&workDate=" + date + "&availableOnly=false", adminAuth, null));
    }

    protected JsonNode findSlot(JsonNode slots, String start) {
        for (JsonNode s : slots) {
            if (s.path("slotStart").asText().startsWith(start)) {
                return s;
            }
        }
        return null;
    }

    protected MvcResult holdSlot(String tenantCode, String slotId) throws Exception {
        return post("/api/v1/public/appointments/slots/" + slotId + "/hold", null, tenantCode, map("holdingMinutes", 10));
    }

    protected MvcResult book(String tenantCode, String slotId, String holdingToken, String name, String phone) throws Exception {
        return post("/api/v1/public/appointments", null, tenantCode, map(
                "slotId", slotId,
                "holdingToken", holdingToken,
                "customerName", name,
                "customerPhone", phone,
                "customerEmail", "khach." + phone + "@example.com"));
    }

    /** Giữ chỗ rồi xác nhận đặt hẹn qua cổng công cộng; trả về dữ liệu cuộc hẹn. */
    protected JsonNode holdAndBook(String tenantCode, String slotId, String name, String phone) throws Exception {
        MvcResult hold = holdSlot(tenantCode, slotId);
        if (status(hold) != 200) {
            throw new AssertionError("Không giữ được chỗ để chuẩn bị dữ liệu: " + describe(hold));
        }
        MvcResult booked = book(tenantCode, slotId, data(hold).path("holdingToken").asText(), name, phone);
        if (status(booked) != 201) {
            throw new AssertionError("Không đặt được hẹn để chuẩn bị dữ liệu: " + describe(booked));
        }
        return data(booked);
    }
}
