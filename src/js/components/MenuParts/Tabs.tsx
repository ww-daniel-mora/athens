import * as React from 'react';
import { Button, Flex } from '@chakra-ui/react';
import { herePart } from './PartButton';

export interface TabsProps {
  /** For assistive technology. */
  label: string;
  pages: { title: string; isUnread?: boolean }[];
  /** The page that is open. */
  here?: string;
  onOpen(title: string, event: React.MouseEvent): void;
}

/** Pages as tabs. They scroll sideways when there are more than fit. */
export const Tabs = ({ label, pages, here, onOpen }: TabsProps) => {
  const current = React.useRef<HTMLButtonElement>(null);
  React.useEffect(() => {
    // In a new Chrome this gives a promise, which React must not get.
    current.current?.scrollIntoView({ block: 'nearest', inline: 'nearest' });
  }, [here]);
  return (
    <Flex as="nav" aria-label={label} flex="1 1 0" minWidth={0} alignItems="stretch" overflowX="auto" css={{ scrollbarWidth: 'none' }}>
      {pages.map(({ title, isUnread }) => {
        const isHere = title === here;
        return (
          <Button
            key={title}
            ref={isHere ? current : undefined}
            variant="ghost"
            size="sm"
            height="100%"
            flexShrink={0}
            maxWidth="14rem"
            px={3.5}
            fontSize="var(--athens-menu-size)"
            fontWeight={isHere || isUnread ? 'bold' : 'medium'}
            aria-current={isHere ? 'page' : undefined}
            {...herePart(isHere)}
            borderRadius={0}
            onClick={event => onOpen(title, event)}
          >
            <span style={{ overflow: 'hidden', textOverflow: 'ellipsis' }}>{title}</span>
          </Button>
        );
      })}
    </Flex>
  );
};
