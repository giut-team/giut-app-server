package com.giut.server.notification.service;

import com.giut.server.global.alert.DiscordAlertService;
import com.giut.server.notification.config.PushProperties;
import com.giut.server.notification.push.PushGateway;
import com.giut.server.notification.push.PushGatewayException;
import com.giut.server.notification.service.PushDeliveryStore.ClaimedPush;
import com.giut.server.notification.service.PushDeliveryStore.ReceiptCheck;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PushDispatchWorkerTest {

    private final PushDeliveryStore store = mock(PushDeliveryStore.class);
    private final PushGateway gateway = mock(PushGateway.class);
    private final DiscordAlertService discord = mock(DiscordAlertService.class);
    private final PushDispatchWorker worker =
            new PushDispatchWorker(store, gateway, mock(PushProperties.class), Clock.systemUTC(), discord);

    @Test
    void alertsWhenDatabaseWorkFails() {
        RuntimeException claimFailure = new IllegalStateException("claim");
        RuntimeException ticketFailure = new IllegalStateException("tickets");
        RuntimeException requestFailure = new IllegalStateException("request failure");
        RuntimeException recoveryFailure = new IllegalStateException("recovery");
        when(store.claim(anyInt(), any())).thenThrow(claimFailure).thenReturn(List.of(mock(ClaimedPush.class)));
        when(gateway.send(anyList())).thenReturn(List.of())
                .thenThrow(new PushGatewayException("NETWORK_ERROR", "timeout", true));
        when(store.recordTickets(anyList(), anyList(), any())).thenThrow(ticketFailure);
        when(store.recordRequestFailure(anyList(), any(), any())).thenThrow(requestFailure);
        when(store.recoverExpiredLeases(any())).thenThrow(recoveryFailure);

        worker.dispatchOnce();
        verify(discord).notifyJobError("푸시 발송", claimFailure);
        worker.dispatchOnce();
        verify(discord).notifyJobError("푸시 발송", ticketFailure);
        worker.dispatchOnce();
        verify(discord).notifyJobError("푸시 발송", requestFailure);
        worker.recoverOnce();
        verify(discord).notifyJobError("푸시 발송", recoveryFailure);
    }

    @Test
    void alertsWhenReceiptDatabaseWorkFails() {
        RuntimeException findFailure = new IllegalStateException("find receipts");
        RuntimeException saveFailure = new IllegalStateException("save receipts");
        when(store.findReceiptDue(any())).thenThrow(findFailure).thenReturn(List.of(new ReceiptCheck(1L, "ticket")));
        when(gateway.receipts(anyList())).thenReturn(Map.of());
        when(store.recordReceipts(anyList(), anyMap(), any())).thenThrow(saveFailure);

        worker.checkReceiptsOnce();
        verify(discord).notifyJobError("푸시 발송", findFailure);
        worker.checkReceiptsOnce();
        verify(discord).notifyJobError("푸시 발송", saveFailure);
    }
}
