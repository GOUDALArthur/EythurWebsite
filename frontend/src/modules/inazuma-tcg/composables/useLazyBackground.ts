import { computed, ref, shallowRef, watchEffect } from 'vue';

const pending = new WeakMap<Element, () => void>();
let observer: IntersectionObserver | undefined;

function observe(element: Element, reveal: () => void) {
  observer ??= new IntersectionObserver(entries => {
    for (const entry of entries) {
      if (entry.isIntersecting) pending.get(entry.target)?.();
    }
  }, { rootMargin: '400px' });

  pending.set(element, reveal);
  observer.observe(element);
  return () => {
    observer?.unobserve(element);
    pending.delete(element);
  };
}

export function useLazyBackground(getUrl: () => string, lazy = () => true) {
  const backgroundTarget = shallowRef<HTMLElement | null>(null);
  const revealed = ref(false);
  const waiting = computed(() => lazy() && !revealed.value && typeof IntersectionObserver !== 'undefined');

  watchEffect(onCleanup => {
    if (!waiting.value) return;
    const element = backgroundTarget.value;
    if (element) {
      onCleanup(observe(element, () => { revealed.value = true; }));
    }
  });

  const backgroundImage = computed(() => {
    if (waiting.value) return 'none';
    const url = getUrl();
    return url ? `url("${url}")` : 'none';
  });

  return { backgroundTarget, backgroundImage };
}
