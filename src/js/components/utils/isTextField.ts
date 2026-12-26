/** Whether someone types in `element`. */
export const isTextField = (element: Element | null | undefined): element is HTMLElement =>
  !!element?.matches('input, textarea, [contenteditable]:not([contenteditable="false"])');
