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

// Column widths as literal flex shorthand, applied as a direct `flex` prop
// on each header/body cell. Previously expressed as a
// `[role=row] > *:nth-of-type(n)` selector inside TableRoot's `css` prop -
// Panda CSS's static extraction doesn't support that dynamic selector
// pattern, so it silently generated no CSS at all (confirmed by inspecting
// document.styleSheets: no rule for that selector ever existed). Every cell
// fell back to flex-basis: auto (size to content), so rows only occupied as
// much width as their text needed, leaving a large empty gap between the
// last populated cell and the row's actual (correctly-sized) container
// width. Direct style props on the element itself are always statically
// extractable, unlike the dead selector this replaces.
const COLUMN_FLEX = [
  '0 0 calc(100% - 39rem)',
  '0 0 7rem',
  '0 0 16rem',
  '0 0 16rem',
];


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
      transitionTimingFunction="ease-in-out"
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
        flex={COLUMN_FLEX[0]}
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
      <RowTd flex={COLUMN_FLEX[1]} color="foreground.secondary" fontSize="sm">{item[":block/_refs"]?.length || 0}</RowTd>
      <RowTd flex={COLUMN_FLEX[2]} color="foreground.secondary" fontSize="sm">{renderDate(item[":time/modified"])}</RowTd>
      <RowTd flex={COLUMN_FLEX[3]} color="foreground.secondary" fontSize="sm">{renderDate(item[":time/created"])}</RowTd>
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
  const columns = ['title', 'links-count', 'modified', 'created'];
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

  return <Box
    flex="1 1 100%"
    alignSelf="stretch"
    height="var(--app-height)"
    px={4}
    css={{
      "--margin-top": "2rem",
      "--thead-height": "8rem",
    }}
  >
    <TableRoot as="div" role="table" striped
      height="var(--app-height)"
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
              flex={COLUMN_FLEX[index]}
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
        height="calc(var(--app-height) - var(--thead-height))"
        ref={containerRef}
        css={{
          // target the container that renders the row items
          "> div > div": {
            display: "flex",
            justifyContent: "center",
          }
        }}
      >
        <List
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
