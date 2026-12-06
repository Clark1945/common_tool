package com.twitterhub.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AlertServiceTest {

    private JavaMailSender sender;
    private AlertService service;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        sender = mock(JavaMailSender.class);
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(sender);
        when(provider.getObject()).thenReturn(sender);
        service = new AlertService(provider);
        ReflectionTestUtils.setField(service, "enabled", true);
        ReflectionTestUtils.setField(service, "to", "me@example.com");
        ReflectionTestUtils.setField(service, "from", "bot@example.com");
        ReflectionTestUtils.setField(service, "mailHost", "smtp.example.com");
        ReflectionTestUtils.setField(service, "mailUsername", "");
        ReflectionTestUtils.setField(service, "reminderHours", 24L);
        ReflectionTestUtils.setField(service, "frontendBaseUrl", "http://localhost:5173");
    }

    @Test
    void sameProblemOnlyMailedOnce() {
        service.raise(AlertService.CREDENTIAL_INVALID, "憑證失效", "d1");
        service.raise(AlertService.CREDENTIAL_INVALID, "憑證失效", "d2");
        service.raise(AlertService.CREDENTIAL_INVALID, "憑證失效", "d3");
        verify(sender, timeout(2000).times(1)).send(any(SimpleMailMessage.class));
        verifyNoMoreInteractions(sender);
        assertEquals(1, service.activeAlerts().size());
        assertEquals("d3", service.activeAlerts().get(0).detail()); // 細節會更新成最新的
    }

    @Test
    void resolveSendsRecoveryOnlyWhenWasActive() {
        service.resolve(AlertService.FETCH_FAILING, "沒事"); // 沒有告警過 → 不寄
        service.raise(AlertService.FETCH_FAILING, "連續失敗", "x");
        verify(sender, timeout(2000).times(1)).send(any(SimpleMailMessage.class));
        service.resolve(AlertService.FETCH_FAILING, "恢復了");
        ArgumentCaptor<SimpleMailMessage> cap = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender, timeout(2000).times(2)).send(cap.capture());
        assertTrue(cap.getAllValues().get(1).getSubject().contains("已恢復"));
        assertTrue(service.activeAlerts().isEmpty());
    }

    @Test
    void mailGoesToConfiguredRecipient() {
        service.raise(AlertService.STALE, "停擺", "x");
        ArgumentCaptor<SimpleMailMessage> cap = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender, timeout(2000)).send(cap.capture());
        assertArrayEquals(new String[]{"me@example.com"}, cap.getValue().getTo());
        assertTrue(cap.getValue().getSubject().contains("告警"));
        assertTrue(cap.getValue().getText().contains("/admin/accounts"));
    }

    @Test
    void notConfiguredNeverThrowsAndStillTracksAlert() {
        ReflectionTestUtils.setField(service, "mailHost", "");
        assertFalse(service.isEmailConfigured());
        assertDoesNotThrow(() -> service.raise(AlertService.RATE_LIMITED, "限流", "x"));
        verifyNoInteractions(sender);
        assertEquals(1, service.activeAlerts().size()); // 管理頁仍看得到
    }

    @Test
    void mailFailureDoesNotBreakCaller() {
        doThrow(new RuntimeException("smtp down")).when(sender).send(any(SimpleMailMessage.class));
        assertDoesNotThrow(() -> service.raise(AlertService.FETCH_FAILING, "失敗", "x"));
        verify(sender, timeout(2000)).send(any(SimpleMailMessage.class));
    }

    @Test
    void warningIsShownButNeverMailed() {
        service.raiseWarning(AlertService.ANNICT_FAILED, "Annict 失敗", "token 無效");
        service.raiseWarning(AlertService.ANNICT_FAILED, "Annict 失敗", "token 無效(第二次)");
        verifyNoInteractions(sender);                       // 不寄信
        assertEquals(1, service.activeAlerts().size());
        assertEquals("WARNING", service.activeAlerts().get(0).level());
        service.resolve(AlertService.ANNICT_FAILED, "恢復");
        verifyNoInteractions(sender);                       // 解除時也不寄「已恢復」信
        assertTrue(service.activeAlerts().isEmpty());
    }

    @Test
    void urgentAlertIsNotDowngradedByWarning() {
        service.raise(AlertService.CREDENTIAL_INVALID, "憑證失效", "x");
        verify(sender, timeout(2000)).send(any(SimpleMailMessage.class));
        service.raiseWarning(AlertService.CREDENTIAL_INVALID, "較輕的提醒", "y");
        assertEquals("URGENT", service.activeAlerts().get(0).level());
    }

    @Test
    void testMailReportsReasonWhenSmtpFails() {
        doThrow(new RuntimeException("Authentication failed")).when(sender).send(any(SimpleMailMessage.class));
        RuntimeException e = assertThrows(RuntimeException.class, () -> service.sendTest());
        assertTrue(e.getMessage().contains("Authentication failed"));
    }
}
