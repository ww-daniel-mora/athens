import { forwardRef } from 'react';
import {
  chakra,
  Button,
  ButtonGroup,
  Center,
  Heading,
  Text,
} from '@chakra-ui/react';
import { ErrorBoundary } from "react-error-boundary";

// Where the theme has what links to the page beside it, a page is an open book: the page
// at the left, its references at the right, and a fold between them.
const beside = '.main-content[data-references="beside"] &';
const spread = '@container page (min-width: 54rem)';

const pageStyles = {
  container: {
    display: "flex",
    flexDirection: "column",
    alignSelf: "stretch",
    width: "100%",
    maxWidth: "var(--athens-page-width)",
    marginInline: "var(--athens-page-margin)",
    transitionProperty: "background",
    transitionTimingFunction: "ease-in-out",
    transitionDuration: "fast",
    "--page-left-gutter-width": "1em",
    "--page-right-gutter-width": "3.5em",
    [beside]: {
      containerType: "inline-size",
      containerName: "page",
      flexGrow: 1,
      maxWidth: "calc(2 * var(--athens-page-width))",
    },
  },
  leaves: {
    display: "contents",
    [spread]: {
      [beside]: {
        display: "grid",
        flexGrow: 1,
        gridTemplateColumns: "repeat(2, minmax(0, 1fr))",
        gridTemplateRows: "auto 1fr",
        position: "relative",
        _before: {
          content: '""',
          position: "absolute",
          insetBlock: 0,
          left: "calc(50% - 2.5rem)",
          width: "5rem",
          background: "var(--athens-page-fold)",
          pointerEvents: "none",
        },
        "& > *": { gridColumn: 1 },
        "& > .page-footer": {
          gridColumn: 2,
          gridRow: "1 / span 2",
          paddingTop: "3.5rem",
          paddingInline: "3rem 2rem",
        },
      },
    },
  },
  header: {
    // Hardcoded px/pt (32px each) instead of the --page-padding custom
    // property body/footer already key off of - fine at the width this
    // was designed for (a full page view), but RightSidebar.tsx's
    // SidebarItem deliberately sets --page-padding: 0rem for its own
    // embedded block-page view (a much narrower container than a full
    // page), and this component never participated: two fixed 32px
    // paddings against a container that can be well under 100px wide
    // left almost nothing for the title, wrapping every character onto
    // its own line (confirmed live: a task's title in the right sidebar
    // rendered as an unreadable single-character-per-line column -
    // measured available width 67.8px minus 64px of fixed padding
    // leaves 3.8px, exactly matching the observed collapse).
    pt: "var(--page-padding, 2rem)",
    px: "var(--page-padding, 2rem)",
    position: 'relative',
    pb: 4,
    alignItems: "center",
    fontSize: "md",
    containerType: "inline-size",
    _after: {
      content: '""',
      display: "block",
      height: "var(--athens-title-rule-height)",
      marginTop: "calc(var(--athens-title-rule-height) * 0.8)",
      background: "var(--athens-title-rule)",
    },
  },
  headerImage: {
    marginTop: 4,
    borderRadius: "md",
    width: "100%",
    height: "auto",
    objectFit: "cover",
    objectPosition: "center",
  },
  overline: {
    color: "foreground.secondary",
    fontSize: "sm",
    fontWeight: "semibold",
    "& svg": {
      // v3's Icon recipe defaults to size "inherit" (no width/height at all,
      // unlike v2's implicit 1em) - a bare icon with nothing else constraining
      // it (no Button/IconButton ancestor providing its own icon sizing) can
      // render at an arbitrary, unbounded size. Restore the 1em v2 had.
      width: "1em",
      height: "1em",
      mr: 1,
      verticalAlign: "-0.125em",
    },
  },
  title: {
    gridArea: "title",
    position: 'relative',
    overflow: 'visible',
    whiteSpace: 'pre-line',
    wordBreak: 'break-word',
    fontFamily: "heading",
    fontWeight: "var(--athens-title-weight)",
    letterSpacing: "var(--athens-title-spacing)",
    fontVariationSettings: "var(--athens-title-variation)",
    flexGrow: 1,
    margin: 0,
    // A large title gets smaller where a word of it would not fit the header.
    fontSize: "min(var(--athens-title-size), 18cqi)",
    fontStyle: "var(--athens-title-style)",
    textTransform: "var(--athens-title-case)",
    textAlign: "var(--athens-title-align)",
    padding: "var(--athens-title-padding)",
    border: "var(--athens-title-edge)",
  },
  body: {
    px: "calc(var(--page-padding) - 1em)",
    pr: "calc(var(--page-padding) - var(--page-right-gutter-width) + 1.5em)",
    p: 8,
    py: 4,
    fontSize: "var(--athens-text-size)",
  },
  footer: {
    p: "var(--page-padding)",
    pt: 4,
    px: 8,
    pb: 8,
    fontSize: "var(--athens-text-size)",
  },
};

export const Page = forwardRef((props, ref) => {
  const { children, size, variant, colorScheme, ...rest } = props;

  return (
    <ErrorBoundary FallbackComponent={() => <Text p={4}>This page couldn't be shown. Reload to try again.</Text>}>
      <chakra.article
        ref={ref}
        css={pageStyles.container}
        {...rest}
      >
        <chakra.div css={pageStyles.leaves}>{children}</chakra.div>
      </chakra.article>
    </ErrorBoundary>
  );
});

export const PageHeader = forwardRef((props, ref) => {
  const { children, ...rest } = props;

  return (
    <chakra.header
      ref={ref}
      className="page-header"
      css={pageStyles.header}
      {...rest}
    >
      {children}
    </chakra.header>
  );
});

export const PageTitle = forwardRef((props, ref) => {
  const { children, ...rest } = props;

  return (
    <chakra.h1
      ref={ref}
      css={pageStyles.title}
      {...rest}
    >
      {children}
    </chakra.h1>
  );
});

export const PageOverline = forwardRef((props, ref) => {
  const { children, ...rest } = props;

  return (
    <chakra.span
      ref={ref}
      css={pageStyles.overline}
      {...rest}
    >
      {children}
    </chakra.span>
  );
});

export const PageHeaderImage = forwardRef((props, ref) => {
  const { ...rest } = props;

  return (
    <chakra.div ref={ref} display="grid">
      <chakra.img
        css={{
          ...pageStyles.headerImage,
          gridArea: '1 / 1',
          filter: 'blur(2vmin)',
          opacity: 0.5,
          zIndex: -1,
        }}
        {...rest}
      />
      <chakra.img
        ref={ref}
        css={{
          ...pageStyles.headerImage,
          gridArea: '1 / 1',
        }}
        shadow="page"
        {...rest}
      />
    </chakra.div>
  );
});

export const PageBody = forwardRef((props, ref) => {
  const { children, ...rest } = props;

  return (
    // A div, not <main>: a page body can render many times at once (daily
    // notes, sidebar items), and a document may have only one main landmark.
    // The single <main> lives on MainContent.
    <chakra.div
      ref={ref}
      css={pageStyles.body}
      {...rest}
    >
      {children}
    </chakra.div>
  );
});

export const PageFooter = forwardRef((props, ref) => {
  const { children, ...rest } = props;

  return (
    <chakra.footer
      ref={ref}
      className="page-footer"
      css={pageStyles.footer}
      {...rest}
    >
      {children}
    </chakra.footer>
  );
});

export const PageNotFound = ({ title, onCreate, onSeeAllPages }) => {
  return <Center height="var(--app-height)" gap="1rem" px={4} flexDirection="column" textAlign="center">
    <Heading>{title ? `There is no page “${title}”` : 'Nothing is here'}</Heading>
    <Text color="foreground.secondary" textWrap="balance">
      {title ? 'It may have another name now, or someone deleted it.' : 'Someone may have deleted this page or block.'}
    </Text>
    <ButtonGroup>
      {onCreate && <Button onClick={onCreate}>Create this page</Button>}
      <Button variant={onCreate ? 'ghost' : undefined} onClick={onSeeAllPages}>See all pages</Button>
    </ButtonGroup>
  </Center>
}

export const TitleContainer = forwardRef(({ children, isEditing, ...rest }, ref) => {
  return (<chakra.h1
    ref={ref}
    className={[
      'page-title',
      isEditing && 'is-editing',
    ].filter(Boolean).join(' ')}
    css={{
      ...pageStyles.title,
      "--block-surface-color": "var(--athens-title-fill)",
      background: "var(--block-surface-color)",
      display: "grid",
      gridTemplateAreas: "'main'",
      color: "var(--athens-title-color)",
      alignItems: "stretch",
      justifyContent: "stretch",
      lineHeight: "1.3",
      position: "relative",
      overflow: "visible",
      zIndex: 2,
      flexGrow: 1,
      wordBreak: "break-word",
      "& textarea, & .textarea": {
        display: "block",
        lineHeight: "inherit",
        fontWeight: "inherit",
        fontStyle: "inherit",
        fontVariationSettings: "inherit",
        letterSpacing: "inherit",
        textTransform: "inherit",
        textAlign: "inherit",
        appearance: "none",
        cursor: "text",
        resize: "none",
        transform: "translate3d(0,0,0)",
        color: "inherit",
        outline: "none",
        overflow: "hidden",
        padding: "0",
        background: "var(--block-surface-color)",
        gridArea: "main",
        minHeight: "100%",
        margin: "0",
        caretColor: "var(--chakra-colors-link)",
        fontSize: "inherit",
        borderRadius: "sm",
        border: "0",
        opacity: "0",
        fontFamily: "inherit",
      },
      "& textarea:focus, & .textarea:focus": {
        opacity: 1,
      },
      "& textarea:focus + *, & .textarea:focus + *": {
        opacity: "0",
      },
      "& .is-editing": {
        zIndex: 3,
        lineHeight: "inherit",
        opacity: 1,
      },
      "& span.text-run": {
        pointerEvents: "none",
        "& > a": {
          position: "relative",
          zIndex: 2,
          pointerEvents: "all",
        }
      },
      "& span": {
        gridArea: "main",
        pointerEvents: "none",
        "& a, & button, & .link": {
          position: "relative",
          zIndex: 2,
          pointerEvents: "all",
        },
      },
      "& abbr": {
        gridArea: "main",
        zIndex: 4,
        "& > span": {
          position: "relative",
          zIndex: 2,
        }
      },
      "& code, & pre": {
        fontFamily: "code",
        fontSize: "0.85em",
      },
      "& .media-16-9": {
        height: 0,
        width: "calc(100% - 0.25rem)",
        zIndex: 1,
        transformOrigin: "right center",
        transitionDuration: "0.2s",
        transitionTimingFunction: "ease-in-out",
        transitionProperty: "common",
        paddingBottom: "56.25%",
        marginBlock: "0.25rem",
        marginInlineEnd: "0.25rem",
        position: "relative",
      },
      "& iframe": {
        border: 0,
        boxShadow: "inset 0 0 0 0.125rem",
        position: "absolute",
        height: "100%",
        width: "100%",
        cursor: "default",
        top: 0,
        right: 0,
        left: 0,
        bottom: 0,
        borderRadius: "sm",
      },
      "& img": {
        borderRadius: "sm",
        maxWidth: "calc(100% - 0.25rem)",
      },
      "& h1": { fontSize: "xl" },
      "& h2": { fontSize: "lg" },
      "& h3": { fontSize: "md" },
      "& h4": { fontSize: "sm" },
      "& h5": { fontSize: "xs" },
      "& h6": { fontSize: "xs" },
      "& blockquote": {
        marginInline: "0.5em",
        marginBlock: "0.125rem",
        paddingBlock: "calc(0.5em - 0.125rem - 0.125rem)",
        paddingInline: "1.5em",
        borderRadius: "sm",
        background: "background.basement",
        borderInlineStart: "1px solid",
        borderColor: "separator.divider",
        color: "foreground.primary",
      },
      "& mark.contents.highlight": {
        padding: "0 0.2em",
        borderRadius: "xs",
        background: "gold",
        color: "goldContrast",
      }
    }}
    {...rest}>
    {children}
  </chakra.h1>)
});
