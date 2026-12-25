import * as React from 'react';
import { Box, BoxProps } from '@chakra-ui/react';

// A table that scrolls sideways. `data-more-right` is set while columns are
// hidden past its right edge.
export const TableScroller = ({ children, ...props }: BoxProps) => {
  const ref = React.useRef<HTMLDivElement>(null);
  const [moreRight, setMoreRight] = React.useState(false);

  const measure = React.useCallback(() => {
    const el = ref.current;
    // Under a pixel of slack: scroll positions are fractional on a phone.
    setMoreRight(el.scrollWidth - el.clientWidth - el.scrollLeft > 1);
  }, []);

  // Rows, columns and the window can all change the answer.
  React.useLayoutEffect(() => {
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(ref.current);
    observer.observe(ref.current.firstElementChild);
    return () => observer.disconnect();
  }, [measure]);

  return (
    <Box ref={ref} onScroll={measure} data-more-right={moreRight ? '' : undefined} overflowX="auto" {...props}>
      {children}
    </Box>
  );
};
