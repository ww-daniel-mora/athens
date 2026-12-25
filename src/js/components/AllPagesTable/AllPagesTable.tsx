import React from 'react';
import { ChevronDownIcon, ChevronUpIcon } from '@/Icons/Icons';
import { List, RowComponentProps } from 'react-window';
import { Button, Box, Table } from '@chakra-ui/react';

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

const COLUMNS = ['title', 'links-count', 'modified', 'created'];

// Widths of the header's and the rows' cells. The date columns are there only
// when the table itself has room for them: a sidebar can leave it narrow in a
// wide window. The keys need the `&`, or Chakra takes them for property names.
const COLUMN_CSS = {
  "& [role=row] > *:nth-of-type(1)": { flex: "1 1 0", minWidth: 0 },
  "& [role=row] > *:nth-of-type(2)": { flex: "0 0 7rem" },
  "& [role=row] > *:nth-of-type(n+3)": { flex: "0 0 16rem" },
  "& [role=row] > [role=cell]:nth-of-type(n+2)": { color: "foreground.secondary", fontSize: "sm" },
  "@container (max-width: 52rem)": {
    "& [role=row] > *:nth-of-type(2)": { flex: "0 0 4rem" },
    "& [role=row] > *:nth-of-type(n+3)": { display: "none" },
  },
};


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

type VirtualRowProps = { rows: any[] };

const Row = ({ index, rows, style }: RowComponentProps<VirtualRowProps>) => {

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
      <RowTd>{renderDate(item[":time/modified"])}</RowTd>
      <RowTd>{renderDate(item[":time/created"])}</RowTd>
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
  const rows = React.useMemo(() => sortedPages.map((row) => {
    return {
      ...row,
      onClick: (e) => onClickItem(e, row[":node/title"]),
      ":time/modified": dateFormatFn(row[":time/modified"]),
      ":time/created": dateFormatFn(row[":time/created"]),
    }
  }), [sortedPages]);
  const rowProps = React.useMemo(() => ({ rows }), [rows]);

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
    containerType="inline-size"
    css={{
      "--margin-top": "2rem",
      "--thead-height": "8rem",
    }}
  >
    <TableRoot as="div" role="table" striped
      height={tableHeight}
      css={COLUMN_CSS}
    >
      <Thead as="div" role="rowgroup">
        <Tr
          as="div"
          role="row"
          display="flex"
          width="min(75rem, 100%)"
        >
          {COLUMNS.map((column, index) => {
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
