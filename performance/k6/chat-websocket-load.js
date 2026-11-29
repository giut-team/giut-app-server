import { SharedArray } from 'k6/data';
import { vu } from 'k6/execution';
import http from 'k6/http';
import { Counter, Rate, Trend } from 'k6/metrics';
import ws from 'k6/ws';

const vus = Number(__ENV.CHAT_VUS || 10);
const durationMs = Number(__ENV.K6_MEASURE_SECONDS || 15) * 1000;
const intervalMs = Number(__ENV.K6_MESSAGE_INTERVAL_MS || 250);
const senderUrl = __ENV.SENDER_BASE_URL || 'http://127.0.0.1:38088';
const receiverUrl = __ENV.RECEIVER_WS_URL || 'ws://127.0.0.1:38089/ws/chat';
const fixturePath = __ENV.CHAT_FIXTURE_PATH;
if (!fixturePath || ![vus, durationMs, intervalMs].every(value => Number.isSafeInteger(value) && value > 0)) {
  throw new Error('CHAT_FIXTURE_PATH와 양의 정수 VU, 측정 시간, 발송 간격이 필요합니다.');
}

const fixtures = new SharedArray('chat test fixture', () => [JSON.parse(open(fixturePath))]);
const ready = new Rate('chat_subscription_ready');
const sent = new Counter('chat_posts_attempted');
const accepted = new Counter('chat_posts_accepted');
const sentFailed = new Counter('chat_posts_failed');
const delivered = new Counter('chat_deliveries');
const missing = new Counter('chat_missing');
const duplicates = new Counter('chat_duplicates');
const deliveryTime = new Trend('chat_delivery_ms', true);

export const options = {
  scenarios: {
    cross_node_chat: { executor: 'per-vu-iterations', vus, iterations: 1, maxDuration: `${durationMs + 25_000}ms` },
  },
  thresholds: {
    chat_subscription_ready: ['rate==1'],
    chat_deliveries: ['count>0'],
    chat_posts_failed: ['count==0'],
    chat_missing: ['count==0'],
    chat_duplicates: ['count==0'],
  },
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
};

export function setup() {
  const { senderToken, rooms } = fixtures[0];
  if (!senderToken || !Array.isArray(rooms) || rooms.length < vus ||
      rooms.slice(0, vus).some(room => !Number.isSafeInteger(room.roomId) || !room.receiverToken)) {
    throw new Error('시드 발신자 토큰과 VU별 채팅방·수신자 토큰이 필요합니다.');
  }
  return { startsAt: Date.now() + 6000 };
}

export default function ({ startsAt }) {
  const { senderToken, rooms } = fixtures[0];
  const { roomId, receiverToken } = rooms[vu.idInTest - 1];
  const url = `${senderUrl}/api/chat-rooms/${roomId}/messages`;
  const requestParams = {
    headers: { Authorization: `Bearer ${senderToken}`, 'Content-Type': 'application/json' },
    timeout: '2s',
    tags: { name: 'chat-message-send' },
  };
  const stopAt = startsAt + durationMs;
  const messages = new Map();
  const probeId = crypto.randomUUID();
  let probeReceived = false;
  let measured = false;
  let completed = false;
  let repeated = 0;

  function post(clientMessageId, content) {
    const response = http.post(url, JSON.stringify({ clientMessageId, content }), requestParams);
    return response.status === 200 || response.status === 201;
  }

  function sendMessage() {
    if (Date.now() >= stopAt) return;
    const id = crypto.randomUUID();
    const attemptedAt = Date.now();
    sent.add(1);
    if (post(id, 'k6 서버 간 채팅')) {
      messages.set(id, { attemptedAt, received: false });
      accepted.add(1);
    } else {
      sentFailed.add(1);
    }
  }

  ws.connect(receiverUrl, {
    headers: {
      Authorization: `Bearer ${receiverToken}`,
      Origin: __ENV.CHAT_ORIGIN || 'http://localhost:3000',
      'Sec-WebSocket-Protocol': 'v12.stomp',
    },
  }, socket => {
    socket.on('open', () => socket.send('CONNECT\naccept-version:1.2\nhost:localhost\n\n\x00'));
    socket.on('message', frame => {
      if (frame.startsWith('CONNECTED\n')) {
        socket.send(`SUBSCRIBE\nid:chat\ndestination:/user/queue/chat-rooms/${roomId}\n\n\x00`);
        // The simple broker does not acknowledge SUBSCRIBE with a receipt. Confirm it with a probe.
        socket.setTimeout(() => post(probeId, 'k6 구독 확인'), 250);
        return;
      }
      if (!frame.startsWith('MESSAGE\n')) return;
      const separator = frame.indexOf('\n\n');
      const { clientMessageId } = JSON.parse(frame.slice(separator + 2).replace(/\x00$/, ''));
      if (clientMessageId === probeId) {
        probeReceived = true;
        return;
      }
      const message = messages.get(clientMessageId);
      if (!message) return;
      if (message.received) {
        repeated++;
        return;
      }
      message.received = true;
      deliveryTime.add(Date.now() - message.attemptedAt);
    });

    socket.setTimeout(() => {
      if (!probeReceived) return;
      measured = true;
      sendMessage();
      socket.setInterval(sendMessage, intervalMs);
    }, Math.max(1, startsAt - Date.now()));

    socket.setTimeout(() => {
      completed = true;
      socket.close();
    }, Math.max(1, stopAt + 3000 - Date.now()));
  });

  let received = 0;
  for (const message of messages.values()) {
    if (message.received) received++;
  }
  ready.add(measured && completed);
  sentFailed.add(0);
  delivered.add(received);
  missing.add(messages.size - received);
  duplicates.add(repeated);
}
