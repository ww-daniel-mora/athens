import { createContext, forwardRef, useContext } from 'react';
import { chakra } from '@chakra-ui/react';
import { InboxIcon } from '@/Icons/Icons';

// Chakra v3 migration: v2's multi-part component config (useMultiStyleConfig/StylesProvider/
// useStyles, driven by theme.js's old "Empty" component recipe) has no direct v3 equivalent for
// a custom (non-Chakra-builtin) component - v3's replacement (defineSlotRecipe) is part of the
// still-deferred theme "components" conversion (see theme.js). Empty's size prop is genuinely
// used at different values across call sites (sm/lg - see athens.views.left-sidebar.shortcuts/
// tasks, notifications.popover, right-sidebar.core), unlike Page's, so the old baseStyle+sizes
// merge is inlined here per-size as static style objects, with a small local context standing in
// for StylesProvider/useStyles so EmptyIcon/EmptyTitle/EmptyMessage still pick up their parent
// Empty's size-appropriate part style.
const emptyBaseStyles = {
  container: {
    display: "flex",
    alignItems: "center",
    flexDirection: "column",
    height: "100%",
    maxHeight: "min(30em, max-content)",
  },
  icon: {
    color: 'foreground.tertiary',
  },
  title: {
    fontWeight: 'semibold',
    textAlign: 'center',
    color: 'foreground.secondary',
  },
  message: {
    fontWeight: 'normal',
    textAlign: 'center',
    color: 'foreground.secondary',
  },
};

const emptySizes = {
  sm: {
    container: { p: 2, px: 4 },
    icon: { boxSize: 6, mb: 1 },
    title: { fontSize: 'sm' },
    message: { fontSize: 'xs' },
  },
  md: {
    container: { p: 4 },
    icon: { boxSize: 8, mb: 2 },
    title: { fontSize: 'md' },
    message: { fontSize: 'sm' },
  },
  lg: {
    container: { p: 6 },
    icon: { boxSize: 10, mb: 3 },
    title: { fontSize: 'lg' },
    message: { fontSize: 'md' },
  },
};

const emptyStylesForSize = (size) => {
  const sizeStyle = emptySizes[size] || emptySizes.md;
  return {
    container: { ...emptyBaseStyles.container, ...sizeStyle.container },
    icon: { ...emptyBaseStyles.icon, ...sizeStyle.icon },
    title: { ...emptyBaseStyles.title, ...sizeStyle.title },
    message: { ...emptyBaseStyles.message, ...sizeStyle.message },
  };
};

const EmptyStylesContext = createContext(emptyStylesForSize('md'));
const useEmptyStyles = () => useContext(EmptyStylesContext);

export const EmptyIcon = forwardRef(({ Icon = InboxIcon, ...props }, ref) => {
  const { children, ...rest } = props;
  const styles = useEmptyStyles();
  return <Icon __css={styles.icon} ref={ref} {...rest} >{children}</Icon>
});

export const EmptyTitle = forwardRef((props, ref) => {
  const { children, ...rest } = props;
  const styles = useEmptyStyles();
  return <chakra.h2 __css={styles.title} size="sm" ref={ref} {...rest}>{children}</chakra.h2>
});

export const EmptyMessage = forwardRef((props, ref) => {
  const { children, ...rest } = props;
  const styles = useEmptyStyles();
  return <chakra.p __css={styles.message} ref={ref} {...rest}>{children}</chakra.p>
});

export const Empty = forwardRef((props, ref) => {
  const { size = 'md', variant, children, ...rest } = props
  const styles = emptyStylesForSize(size);

  return (
    <chakra.div __css={styles.container} ref={ref} {...rest}>
      <EmptyStylesContext.Provider value={styles}>{children}</EmptyStylesContext.Provider>
    </chakra.div>)
});
