package com.minhnbnt.fashionstore.features.voucher.controller;

import com.minhnbnt.fashionstore.config.SecurityConfig;
import com.minhnbnt.fashionstore.dto.voucher.AdminVoucherResponse;
import com.minhnbnt.fashionstore.dto.voucher.AdminVoucherStatsResponse;
import com.minhnbnt.fashionstore.features.voucher.service.AdminVoucherService;
import com.minhnbnt.fashionstore.model.VoucherDiscountType;
import com.minhnbnt.fashionstore.model.VoucherStatus;
import com.minhnbnt.fashionstore.model.VoucherVisibility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({AdminVoucherController.class, PublicAdminVoucherController.class})
@Import(SecurityConfig.class)
class AdminVoucherControllerTest {

    private static final UUID ADMIN_ID = UUID.randomUUID();

    private static final String VALID_BODY = """
        {"code":"SUMMER15","name":"Chào hè","description":"Giảm 15%",
         "discountType":"PERCENTAGE","discountValue":15,"maxDiscountAmount":50000,
         "minOrderSubtotal":200000,"visibility":"PUBLIC","usageLimit":100,
         "startsAt":"2026-11-26T09:00:00Z","endsAt":"2026-12-26T11:00:00Z","active":true}
        """;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @MockitoBean
    private AdminVoucherService vouchers;

    private static RequestPostProcessor admin() {
        return jwt()
            .jwt(builder -> builder.subject(ADMIN_ID.toString()))
            .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }

    private static AdminVoucherResponse sample(UUID id, boolean active) {
        var now = Instant.parse("2026-11-26T10:00:00Z");
        return new AdminVoucherResponse(
            id, "SUMMER15", "Chào hè", "Giảm 15%", VoucherDiscountType.PERCENTAGE, 15L,
            50_000L, 200_000L, VoucherVisibility.PUBLIC, 100, 0,
            now.minusSeconds(60), now.plusSeconds(3600), active, VoucherStatus.ONGOING, now, now
        );
    }

    @Test
    void nonAdminGets403() throws Exception {
        mockMvc.perform(get("/api/admin/vouchers")
                .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_BUYER"))))
            .andExpect(status().isForbidden());
        verifyNoInteractions(vouchers);
    }

    @Test
    void adminCreateReturns201AndPassesSubject() throws Exception {
        var id = UUID.randomUUID();
        when(vouchers.create(eq(ADMIN_ID), any())).thenReturn(sample(id, true));

        mockMvc.perform(post("/api/admin/vouchers")
                .with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_BODY))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.code").value("SUMMER15"));

        verify(vouchers).create(eq(ADMIN_ID), any());
    }

    @Test
    void createValidatesBody() throws Exception {
        mockMvc.perform(post("/api/admin/vouchers")
                .with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_BODY.replace("\"name\":\"Chào hè\",", "")))
            .andExpect(status().isBadRequest());

        verify(vouchers, never()).create(any(), any());
    }

    @Test
    void toggleAndDeleteRouteToService() throws Exception {
        var id = UUID.randomUUID();
        when(vouchers.toggleActive(ADMIN_ID, id, false)).thenReturn(sample(id, false));

        mockMvc.perform(patch("/api/admin/vouchers/{id}/active", id)
                .with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":false}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.active").value(false));

        mockMvc.perform(delete("/api/admin/vouchers/{id}", id).with(admin()))
            .andExpect(status().isNoContent());
        verify(vouchers).delete(ADMIN_ID, id);
    }

    @Test
    void statsRouteIsNotShadowedByIdRoute() throws Exception {
        when(vouchers.stats()).thenReturn(new AdminVoucherStatsResponse(5, 2, 1, 1, 0, 1, 9));

        mockMvc.perform(get("/api/admin/vouchers/stats").with(admin()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(5));
        verify(vouchers).stats();
    }

    @Test
    void publicListNeedsNoAuth() throws Exception {
        when(vouchers.listPublic()).thenReturn(List.of());

        mockMvc.perform(get("/api/vouchers"))
            .andExpect(status().isOk());
        verify(vouchers).listPublic();
    }
}
