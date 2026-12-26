import type { ObjectDirective } from 'vue';
import '../styles/cardLight.css';

const reduced = window.matchMedia('(prefers-reduced-motion: reduce)');
const visible = new IntersectionObserver((entries) => {
  for (const entry of entries) entry.target.toggleAttribute('data-lit', entry.isIntersecting);
});
const cleanup = new WeakMap<HTMLElement, () => void>();

export const vCardLight: ObjectDirective<HTMLElement> = {
  mounted(el) {
    visible.observe(el);
    let frame = 0;
    function move(e: PointerEvent) {
      if (reduced.matches || !el.classList.contains('owned') || frame) return;
      frame = requestAnimationFrame(() => {
        frame = 0;
        const rect = el.getBoundingClientRect();
        const unit = (value: number) => String(Math.max(0, Math.min(1, value)));
        el.style.setProperty('--light-x', unit((e.clientX - rect.left) / rect.width));
        el.style.setProperty('--light-y', unit((e.clientY - rect.top) / rect.height));
        el.setAttribute('data-tracking', '');
      });
    }
    function reset() {
      cancelAnimationFrame(frame);
      frame = 0;
      el.removeAttribute('data-tracking');
      el.style.removeProperty('--light-x');
      el.style.removeProperty('--light-y');
    }
    function release(e: PointerEvent) {
      if (e.pointerType !== 'mouse') reset();
    }
    el.addEventListener('pointerenter', move);
    el.addEventListener('pointermove', move);
    el.addEventListener('pointerleave', reset);
    el.addEventListener('pointercancel', reset);
    el.addEventListener('pointerup', release);
    cleanup.set(el, () => {
      visible.unobserve(el);
      reset();
      el.removeEventListener('pointerenter', move);
      el.removeEventListener('pointermove', move);
      el.removeEventListener('pointerleave', reset);
      el.removeEventListener('pointercancel', reset);
      el.removeEventListener('pointerup', release);
    });
  },
  beforeUnmount(el) {
    cleanup.get(el)?.();
    cleanup.delete(el);
  },
};
