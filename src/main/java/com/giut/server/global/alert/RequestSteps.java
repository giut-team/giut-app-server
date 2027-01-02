package com.giut.server.global.alert;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.ArrayList;
import java.util.List;

/** 요청이 느릴 때 어디서 걸렸는지 알림에 적도록, 처리 단계별로 걸린 시간을 요청에 남긴다. */
public final class RequestSteps {

    private static final String ATTRIBUTE = RequestSteps.class.getName();

    private RequestSteps() {
    }

    /**
     * 단계가 실패해도 시간을 남기고 예외는 그대로 던진다. 요청 밖에서 부르면 실행만 한다.
     * 단계 안에서 다른 단계를 재면 시간이 두 번 더해지므로 겹쳐 쓰지 않는다.
     *
     * @param name 알림에 그대로 나가므로 사용자 정보나 토큰을 넣지 않는다.
     */
    public static <T, E extends Exception> T measure(String name, Work<T, E> work) throws E {
        long startedAt = System.nanoTime();
        try {
            return work.run();
        } finally {
            add(new Step(name, System.nanoTime() - startedAt));
        }
    }

    /** 잰 순서대로 준다. 요청이 없거나 잰 단계가 없으면 빈 목록 */
    @SuppressWarnings("unchecked")
    public static List<Step> of(HttpServletRequest request) {
        List<Step> steps = request == null ? null : (List<Step>) request.getAttribute(ATTRIBUTE);
        return steps == null ? List.of() : steps;
    }

    private static void add(Step step) {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes current) {
            HttpServletRequest request = current.getRequest();
            List<Step> steps = new ArrayList<>(of(request));
            steps.add(step);
            request.setAttribute(ATTRIBUTE, steps);
        }
    }

    public record Step(String name, long elapsedNanos) {
    }

    @FunctionalInterface
    public interface Work<T, E extends Exception> {
        T run() throws E;
    }
}
