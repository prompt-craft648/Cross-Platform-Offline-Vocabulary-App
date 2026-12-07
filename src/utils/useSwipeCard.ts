import { useCallback, useRef, useState, type TouchEvent } from 'react';

interface UseSwipeCardOptions {
  enabled: boolean;
  onSwipeRight: () => void;
  onSwipeLeft: () => void;
}

const LOCK_THRESHOLD_PX = 14;
const COMMIT_THRESHOLD_PX = 84;
const FAST_FLICK_PX = 46;
const FAST_FLICK_MS = 230;
const MAX_DRAG_PX = 160;

export function useSwipeCard({
  enabled,
  onSwipeRight,
  onSwipeLeft,
}: UseSwipeCardOptions) {
  const [dragX, setDragX] = useState(0);
  const [isDragging, setIsDragging] = useState(false);

  const dragXRef = useRef(0);
  const justSwipedUntilRef = useRef(0);
  const startRef = useRef<{
    x: number;
    y: number;
    t: number;
    active: boolean;
    locked: 'h' | 'v' | null;
  }>({
    x: 0,
    y: 0,
    t: 0,
    active: false,
    locked: null,
  });

  const reset = useCallback(() => {
    startRef.current = { x: 0, y: 0, t: 0, active: false, locked: null };
    dragXRef.current = 0;
    setDragX(0);
    setIsDragging(false);
  }, []);

  const onTouchStart = useCallback(
    (e: TouchEvent<HTMLElement>) => {
      if (!enabled || e.touches.length !== 1) return;
      const target = e.target as HTMLElement | null;
      const tag = target?.tagName;
      if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || tag === 'BUTTON') return;

      const touch = e.touches[0];
      dragXRef.current = 0;
      startRef.current = {
        x: touch.clientX,
        y: touch.clientY,
        t: Date.now(),
        active: true,
        locked: null,
      };
    },
    [enabled]
  );

  const onTouchMove = useCallback(
    (e: TouchEvent<HTMLElement>) => {
      if (!enabled || !startRef.current.active || e.touches.length !== 1) return;
      const touch = e.touches[0];
      const dx = touch.clientX - startRef.current.x;
      const dy = touch.clientY - startRef.current.y;

      if (startRef.current.locked === null) {
        if (Math.abs(dx) < LOCK_THRESHOLD_PX && Math.abs(dy) < LOCK_THRESHOLD_PX) {
          return;
        }
        if (Math.abs(dx) > LOCK_THRESHOLD_PX && Math.abs(dx) > Math.abs(dy) * 1.35) {
          startRef.current.locked = 'h';
          setIsDragging(true);
        } else {
          startRef.current.locked = 'v';
          return;
        }
      }

      if (startRef.current.locked === 'h') {
        // Gentle rubber-band resistance beyond threshold
        const sign = dx >= 0 ? 1 : -1;
        const abs = Math.abs(dx);
        const eased =
          abs <= COMMIT_THRESHOLD_PX
            ? abs
            : COMMIT_THRESHOLD_PX + (abs - COMMIT_THRESHOLD_PX) * 0.45;
        const clamped = sign * Math.min(MAX_DRAG_PX, eased);
        dragXRef.current = clamped;
        setDragX(clamped);
      }
    },
    [enabled]
  );

  const onTouchEnd = useCallback(() => {
    if (!startRef.current.active) return;
    const wasHorizontal = startRef.current.locked === 'h';
    const elapsed = Math.max(1, Date.now() - startRef.current.t);
    const finalX = dragXRef.current;
    reset();

    if (wasHorizontal) {
      justSwipedUntilRef.current = Date.now() + 260;
    }

    if (!enabled || !wasHorizontal) return;
    const isFastFlick = elapsed <= FAST_FLICK_MS && Math.abs(finalX) >= FAST_FLICK_PX;
    if (finalX >= COMMIT_THRESHOLD_PX || (isFastFlick && finalX > 0)) {
      onSwipeRight();
    } else if (finalX <= -COMMIT_THRESHOLD_PX || (isFastFlick && finalX < 0)) {
      onSwipeLeft();
    }
  }, [enabled, onSwipeLeft, onSwipeRight, reset]);

  const onTouchCancel = useCallback(() => {
    reset();
  }, [reset]);

  const wasJustSwiped = useCallback(() => Date.now() < justSwipedUntilRef.current, []);

  const swipeDirection: 'left' | 'right' | null =
    dragX > 16 ? 'right' : dragX < -16 ? 'left' : null;
  const swipeProgress = Math.min(1, Math.abs(dragX) / COMMIT_THRESHOLD_PX);

  return {
    bind: {
      onTouchStart,
      onTouchMove,
      onTouchEnd,
      onTouchCancel,
    },
    dragX,
    isDragging,
    swipeDirection,
    swipeProgress,
    wasJustSwiped,
  };
}
