import { Button } from "@/components/ui/Button";

/** 서비스에서 AI를 쓸 수 없을 때(운영 미활성화) 안내 문구 (#91). 내부 설정(API 키 등)은 언급하지 않는다. */
export const AI_PREPARING_MESSAGE = "AI 요약 기능은 현재 준비 중입니다.";

/** 프로젝트에서 AI가 꺼져 있을 때 안내 문구 (#91). */
export const AI_PROJECT_OFF_MESSAGE = "이 프로젝트는 AI 기능이 꺼져 있습니다. 프로젝트 오너가 프로젝트 설정에서 켤 수 있습니다.";

/**
 * AI를 쓸 수 없을 때 영역을 숨기지 않고 기능 설명·비활성화된 생성 버튼·안내를 보여 준다 (#91). 버튼은 항상 비활성화이므로
 * 요청(외부 AI 호출)이 일어나지 않는다.
 */
export function AiUnavailableNotice({ description, buttonLabel, message }: { description: string; buttonLabel: string; message: string }) {
  return (
    <>
      <p className="text-sm text-ink-muted">{description}</p>
      <Button size="sm" variant="primary" disabled className="self-start">
        {buttonLabel}
      </Button>
      <p role="status" className="rounded-[var(--radius-control)] bg-subtle px-3 py-2 text-sm text-ink-muted">
        {message}
      </p>
    </>
  );
}
