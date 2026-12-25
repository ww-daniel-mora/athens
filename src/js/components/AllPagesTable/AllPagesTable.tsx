import React from 'react';
import { ChevronDownIcon, ChevronUpIcon } from '@/Icons/Icons';
import { List, RowComponentProps } from 'react-window';
import { Button, Box, Table, useBreakpointValue } from '@chakra-ui/react';

// v3 restructured Table into a compound API: Table/Thead/Tbody/Tr/Th/Td (all flat, all removed)
// -> Table.Root/.Header/.Body/.Row/.ColumnHeader/.Cell (still real <table>/<thead>/<tr>/<th>/
// <td> elements under the hood, just a different component API).
const { Root: TableRoot, Header: Thead, Body: Tbody, Row: Tr, ColumnHeader: Th, Cell: Td } = Table;

const DISPLAY_TITLES = {
  'title': 'Title',
  'links-count': 'Links',
  'modified': 'Modified',
  'created': 'Created',
}

// Column widths, shared by both the header row and every body row via one
// `css` block on TableRoot (see columnWidthCss below) - each column is
// addressed by `[role=row] > *:nth-of-type(n)`, matching both a `[role=row]
// > [role=columnheader]` (header) and `[role=row] > [role=cell]` (body).
//
// This previously silently generated NO css at all: Chakra v3's `css` prop
// (see node_modules/@chakra-ui/react/dist/esm/styled-system/conditions.js)
// only treats an object key as a selector/condition - as opposed to a
// literal (and here nonexistent) CSS property name - if it matches
// `SPECIAL_KEY_REGEX = /^@|&|&$/` (starts with `@`, contains `&` anywhere,
// or starts with `_`). The original key, `"[role=row] > *:nth-of-type(1)"`,
// contains no `&` at all, so `has(key)` returned false and the whole rule
// was silently treated as a no-op style property - no build warning, no
// runtime error, confirmed directly by inspecting document.styleSheets (no
// matching rule ever existed) and by evaluating conditions.js's `has()`
// logic against the literal key. This is a runtime regex check in Chakra
// v3 itself, not a Panda CSS static-extraction limitation - this project
// has no separate Panda build step at all (no panda.config.*).
//
// Prefixing with `&` (Chakra/Emotion's "this element" anchor - the same
// mechanism `&:hover` and `& > svg` use elsewhere in this codebase) fixes
// it: `"& [role=row] > *:nth-of-type(1)"` correctly generates
// `.css-xxx [role=row] > :nth-of-type(1) { ... }`, verified directly against
// a live render (computed style + document.styleSheets both confirmed the
// rule applies).
// Widths apply to both the header row's [role=columnheader] cells and
// body rows' [role=cell] cells (matched by `*`, either part); the
// secondary text color/size is body-only (`[role=cell]` specifically) -
// upstream keeps every header uniformly bold/blue regardless of column.
//
// Below md there are only 2 columns (title, links-count - see
// AllPagesTable's own `columns` below): modified/created are dropped
// entirely rather than squeezed, per
// doc/adr/0028-mobile-responsive-web.md's Rule 2 (graceful
// degradation over a parallel mobile layout) - confirmed live on a real
// phone that the desktop widths below (7rem + 16rem + 16rem = 39rem fixed
// minimum for the last three columns alone, with the title column's own
// width computed as `calc(100% - 39rem)`) go negative on any viewport
// narrower than 39rem/624px, collapsing/overflowing the whole table.
const getColumnWidthCss = (isNarrowViewport: boolean) => (
  isNarrowViewport
    ? {
      "& [role=row] > *:nth-of-type(1)": { flex: "1 1 auto" },
      "& [role=row] > *:nth-of-type(2)": { flex: "0 0 4rem" },
      "& [role=row] > [role=cell]:nth-of-type(2)": { color: "foreground.secondary", fontSize: "sm" },
    }
    : {
      "& [role=row] > *:nth-of-type(1)": { flex: "0 0 calc(100% - 39rem)" },
      "& [role=row] > *:nth-of-type(2)": { flex: "0 0 7rem" },
      "& [role=row] > *:nth-of-type(3)": { flex: "0 0 16rem" },
      "& [role=row] > *:nth-of-type(4)": { flex: "0 0 16rem" },
      "& [role=row] > [role=cell]:nth-of-type(2)": { color: "foreground.secondary", fontSize: "sm" },
      "& [role=row] > [role=cell]:nth-of-type(3)": { color: "foreground.secondary", fontSize: "sm" },
      "& [role=row] > [role=cell]:nth-of-type(4)": { color: "foreground.secondary", fontSize: "sm" },
    }
);


// react-window adds style props to the children, but
// we don't want all of them, and we'd rather not
// override them below.
const removedStyleKeys = ['left', 'right', 'width'];
const filterStyle = (style) => Object.keys(style).reduce((acc, key) => {
  if (!removedStyleKeys.includes(key)) {
    acc[key] = style[key];
  }
  return acc;
}, {});


const renderDate = (date) => {
  if (typeof date === 'string') {
    return date
  } else {
    return "—"
  }
}

const RowTd = ({ children, ...props }: { children?: React.ReactNode; [key: string]: any }) => {
  return (
    <Td as="div" role="cell" {...props}
      transitionProperty="background"
      transitionTimingFunction="ease-out"
      fontVariantNumeric="tabular-nums"
      transitionDuration="fast"
    >
      {children}
    </Td>
  )
}

type VirtualRowProps = { rows: any[]; isNarrowViewport: boolean };

const Row = ({ index, rows, isNarrowViewport, style }: RowComponentProps<VirtualRowProps>) => {

  const item = rows[index];

  return (
    <Tr
      as="div"
      role="row"
      style={filterStyle(style)}
      // react-window's own inline `left`/`width` are stripped by filterStyle
      // above, and this row is still `position: absolute` (that part of the
      // style survives) - `margin: auto` does not center an absolutely
      // positioned element unless `left`/`right` are both explicitly set,
      // so a fixed 75rem width combined with marginLeft/marginRight "auto"
      // silently fell back to the row's static position (flush with the
      // container's own left edge) rather than centering, and 75rem could
      // be wider than the actual content area once the left sidebar takes
      // its share of the viewport - 100vw has no way to know about that.
      // width: min(75rem, 100%) fills the real container (correctly
      // sidebar-aware, from the DOM, not a vw guess) up to a 75rem cap, and
      // needs no explicit centering since it already matches the container.
      width="min(75rem, 100%)"
      display="flex"
      className={index % 2 ? 'index-even' : 'index-odd'}
    >
      <RowTd
        overflow="hidden"
      >
        <Button
          onClick={item.onClick}
          variant="link"
          color="link"
          width="100%"
          display="block"
          justifyContent="flex-start"
          whiteSpace="nowrap"
          textOverflow="ellipsis"
          overflow="hidden"
          textAlign="left"
          padding="0"
        >
          {DISPLAY_TITLES[item[":node/title"]] || item[":node/title"]}
        </Button>
      </RowTd>
      <RowTd>{item[":block/_refs"]?.length || 0}</RowTd>
      {!isNarrowViewport && <RowTd>{renderDate(item[":time/modified"])}</RowTd>}
      {!isNarrowViewport && <RowTd>{renderDate(item[":time/created"])}</RowTd>}
    </Tr>
  )
};

const getHeight = (el) => {
  if (el) {
    return el.offsetHeight;
  } else {
    return 500;
  }
}

export const AllPagesTable = ({ sortedPages, onClickItem, sortedBy, sortDirection, onClickSort, dateFormatFn }) => {
  const containerRef = React.useRef<HTMLDivElement>(null);
  const [containerHeight, setContainerHeight] = React.useState(500);
  // A layout decision (does the row have room for 4 fixed-width columns),
  // so viewport width is the correct signal - see
  // doc/adr/0028-mobile-responsive-web.md's Rule 1.
  const isNarrowViewport = useBreakpointValue({ base: true, md: false }) ?? false;
  const columns = isNarrowViewport
    ? ['title', 'links-count']
    : ['title', 'links-count', 'modified', 'created'];
  const rows = React.useMemo(() => sortedPages.map((row) => {
    return {
      ...row,
      onClick: (e) => onClickItem(e, row[":node/title"]),
      ":time/modified": dateFormatFn(row[":time/modified"]),
      ":time/created": dateFormatFn(row[":time/created"]),
    }
  }), [sortedPages]);
  const rowProps = React.useMemo(() => ({ rows, isNarrowViewport }), [rows, isNarrowViewport]);

  // Watch the window for resizing
  React.useLayoutEffect(() => {
    const updateSize = () => {
      setContainerHeight(getHeight(containerRef.current))
    };
    window.addEventListener("resize", updateSize);
    updateSize();
    return () => window.removeEventListener("resize", updateSize);
  }, [])

  // MainContent pads the safe-area insets, so the table takes what is left.
  const tableHeight = "calc(var(--app-height) - var(--safe-area-inset-top) - var(--safe-area-inset-bottom))";

  return <Box
    flex="1 1 100%"
    alignSelf="stretch"
    height={tableHeight}
    px={4}
    css={{
      "--margin-top": "2rem",
      "--thead-height": "8rem",
    }}
  >
    <TableRoot as="div" role="table" striped
      height={tableHeight}
      css={getColumnWidthCss(isNarrowViewport)}
    >
      <Thead as="div" role="rowgroup">
        <Tr
          as="div"
          role="row"
          display="flex"
          width="min(75rem, 100%)"
        >
          {columns.map((column, index) => {
            return <Th
              as="div"
              role="columnheader"
              key={index}
              height="var(--thead-height)"
            >
              <Button
                onClick={() => onClickSort(column)}
                size="sm"
                variant="link"
                height="1em"
                marginTop="calc(var(--thead-height) - 3em)"
                justifyContent="flex-start"
                display="flex"
              >
                {DISPLAY_TITLES[column] || column}
                {sortedBy === column ?
                  sortDirection === 'asc' ?
                    <ChevronUpIcon /> :
                    <ChevronDownIcon /> :
                  null}
              </Button>
            </Th>
          })}
        </Tr>
      </Thead>
      <Tbody
        as="div"
        role="rowgroup"
        position="relative"
        display="flex"
        width="100%"
        height={`calc(${tableHeight} - var(--thead-height))`}
        ref={containerRef}
        css={{
          // target the container that renders the row items - `&` anchors
          // this to Tbody itself (see getColumnWidthCss above for why the
          // `&` matters: without it this key isn't recognized as a
          // selector at all and silently generates no CSS)
          "& > div > div": {
            display: "flex",
            justifyContent: "center",
          }
        }}
      >
        <List
          // react-window gives its root role="list", which is not a valid child
          // of this rowgroup and orphans the role="row" rows below it.
          role="presentation"
          rowComponent={Row}
          rowCount={rows.length}
          rowHeight={52}
          rowProps={rowProps}
          style={{
            height: containerHeight,
            position: "absolute",
            top: 0,
            left: "auto",
            right: "auto",
            width: "100%",
            paddingBottom: "2rem",
          }}
        />
      </Tbody>
    </TableRoot>
  </Box >
}
