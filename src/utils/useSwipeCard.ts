import { useCallback, useRef, useState, type TouchEvent } from 'react';

interface UseSwipeCardOptions {
  enabled: boolean;
  onSwipeRight: () => void;
  onSwipeLeft: () => void;
}

const LOCK_THRESHOLD_PX = 16;
const COMMIT_THRESHOLD_PX = 88;
const MAX_DRAG_PX = 150;

export function useSwipeCard({
  enabled,
  onSwipeRight,
  onSwipeLeft,
}: UseSwipeCardOptions) {
  const [dragX, setDragX] = useState(0);
  const [isDragging, setIsDragging] = useState(false);

  const startRef = useRef<{ x: number; y: number; active: boolean; locked: 'h' | 'v' | null }>({
    x: 0,
    y: 0,
    active: false,
    locked: null,
  });

  const reset = useCallback(() => {
    startRef.current = { x: 0, y: 0, active: false, locked: null };
    setDragX(0);
    setIsDragging(false);
  }, []);

  const onTouchStart = useCallback(
    (e: TouchEvent<HTMLElement>) => {
      if (!enabled || e.touches.length !== 1) return;
      const target = e.target as HTMLElement | null;
      const tag = target?.tagName;
      if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return;

      const touch = e.touches[0];
      startRef.current = {
        x: touch.clientX,
        y: touch.clientY,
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
        if (Math.abs(dx) > LOCK_THRESHOLD_PX && Math.abs(dx) > Math.abs(dy) * 1.4) {
          startRef.current.locked = 'h';
          setIsDragging(true);
        } else {
          startRef.current.locked = 'v';
          return;
        }
      }

      if (startRef.current.locked === 'h') {
        const clamped = Math.max(-MAX_DRAG_PX, Math.min(MAX_DRAG_PX, dx));
        setDragX(clamped);
      }
    },
    [enabled]
  );

  const onTouchEnd = useCallback(() => {
    if (!startRef.current.active) return;
    const wasHorizontal = startRef.current.locked === 'h';
    const finalX = dragX;
    reset();

    if (!enabled || !wasHorizontal) return;
    if (finalX >= COMMIT_THRESHOLD_PX) {
      onSwipeRight();
    } else if (finalX <= -COMMIT_THRESHOLD_PX) {
      onSwipeLeft();
    }
  }, [dragX, enabled, onSwipeLeft, onSwipeRight, reset]);

  const onTouchCancel = useCallback(() => {
    reset();
  }, [reset]);

  const swipeDirection: 'left' | 'right' | null =
    dragX > 18 ? 'right' : dragX < -18 ? 'left' : null;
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
  };
}
