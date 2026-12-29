import * as React from 'react';
import { Box, Button, Dialog, Flex, Heading, IconButton, Input, Text, VisuallyHidden, useBreakpointValue } from '@chakra-ui/react';
import { ArrowLeftIcon, CheckmarkIcon, SearchIcon, XmarkIcon } from '@/Icons/Icons';
import { useBackCloses } from '@/hooks/useBackCloses';
import { usePointerCoarse } from '@/hooks/usePointerCoarse';
import { fullScreenBelowMd } from '@/utils/fullScreenDialog';

export interface SettingsSection {
  id: string;
  title: string;
  icon: React.ElementType;
  /** The names of what can be set in it, for the search. */
  settings: string[];
  /** Whether what someone changes in it counts at once, without a button. */
  savesItself?: boolean;
}

export interface SettingsGroup {
  id: string;
  title: string;
  /** A sentence that says whom a change in its sections affects. */
  affects: string;
  /** What stands before the title. */
  mark?: React.ReactNode;
  sections: SettingsSection[];
}

export interface SettingsShellProps {
  open: boolean;
  groups: SettingsGroup[];
  /** The id of the section that shows. */
  section: string;
  /** Whether a narrow screen shows the list and not the section. A wide one has both. */
  isListed: boolean;
  /** What became of the last change. */
  outcome?: Outcome;
  onSection: (id: string) => void;
  onList: () => void;
  onClose: () => void;
  /** What is in the section. */
  children: React.ReactNode;
}

const has = (name: string, wanted: string) => name.toLowerCase().includes(wanted);

/** The sections that someone who types this looks for, each with its settings of that name. */
const found = (groups: SettingsGroup[], text: string) => {
  const wanted = text.trim().toLowerCase();
  return groups
    .map(group => ({
      ...group,
      sections: group.sections
        .map(section => ({ ...section, settings: wanted ? section.settings.filter(name => has(name, wanted)) : [] }))
        .filter(section => !wanted || section.settings.length > 0 || has(section.title, wanted) || has(group.title, wanted)),
    }))
    .filter(group => group.sections.length > 0);
};

type Outcome = 'saving' | 'saved' | 'failed';

/** Always there, so that a screen reader hears when it changes. */
const OutcomeNote = ({ outcome }: { outcome?: Outcome }) => (
  <Flex role="status" align="center" gap={1} flexShrink={0} marginInlineEnd={{ base: 3, md: 0 }} fontSize="sm" color={outcome === 'failed' ? 'error' : 'foreground.secondary'}>
    {outcome === 'saving' && 'Saving…'}
    {outcome === 'saved' && <><CheckmarkIcon />Saved</>}
    {outcome === 'failed' && <Text as="span" fontWeight="semibold">Not saved</Text>}
  </Flex>
);

interface SectionListProps extends Pick<SettingsShellProps, 'groups' | 'onSection'> {
  /** The id of the section that shows beside the list. */
  current?: string;
}

const SectionList = ({ groups, current, onSection }: SectionListProps) => {
  const [text, setText] = React.useState('');
  const results = found(groups, text);
  const first = results[0]?.sections[0];

  return (
    <>
      <Box position="relative" flexShrink={0}>
        <Box position="absolute" insetStart={3} top="50%" transform="translateY(-50%)" pointerEvents="none" color="foreground.secondary" display="flex">
          <SearchIcon />
        </Box>
        <Input
          type="search"
          aria-label="Search settings"
          placeholder="Search settings"
          value={text}
          paddingStart={10}
          autoComplete="off"
          enterKeyHint="go"
          onChange={e => setText(e.target.value)}
          onKeyDown={e => {
            if (e.key === 'Enter' && text.trim() && first) onSection(first.id);
            if (e.key === 'Escape') setText('');
          }}
        />
      </Box>
      <Box as="nav" aria-label="Sections" overflowY="auto" minHeight={0} marginInline={-1} paddingInline={1} paddingBottom={2}>
        {results.map(group => (
          <Box key={group.id} marginTop={3}>
            <Flex id={`settings-of-${group.id}`} align="center" gap={2} paddingInline={3} paddingBlock={1} color="foreground.secondary" fontSize="sm" fontWeight="semibold">
              {group.mark}
              <Text as="span" truncate>{group.title}</Text>
            </Flex>
            <Box as="ul" listStyleType="none" aria-labelledby={`settings-of-${group.id}`}>
              {group.sections.map(({ id, title, icon: Icon, settings }) => (
                <li key={id}>
                  <Button
                    variant="ghost"
                    width="100%"
                    height="auto"
                    css={{ minHeight: '36px', '@media (pointer: coarse)': { minHeight: 'var(--touch-target)' } }}
                    paddingInline={3}
                    paddingBlock={1}
                    gap={3}
                    justifyContent="flex-start"
                    textAlign="start"
                    whiteSpace="normal"
                    aria-current={id === current ? 'page' : undefined}
                    data-section={id}
                    _currentPage={{ bg: 'interaction.surface.active' }}
                    onClick={() => onSection(id)}
                  >
                    <Icon />
                    <Box as="span" minWidth={0}>
                      {title}
                      {settings.length > 0 && (
                        <Text as="span" display="block" fontSize="sm" fontWeight="normal" color="foreground.secondary">
                          {settings.join(', ')}
                        </Text>
                      )}
                    </Box>
                  </Button>
                </li>
              ))}
            </Box>
          </Box>
        ))}
      </Box>
      <Text role="status" fontSize="sm" color="foreground.secondary" paddingInline={3}>
        {results.length === 0 && `No setting has “${text.trim()}” in its name.`}
      </Text>
    </>
  );
};

/** One page for all settings: a list of sections beside the one that shows. On a narrow screen it is one or the other. */
export const SettingsShell = ({ open, groups, section, isListed, outcome, onSection, onList, onClose, children }: SettingsShellProps) => {
  const isNarrow = useBreakpointValue({ base: true, md: false }, { ssr: false });
  const isTouch = usePointerCoarse();
  const content = React.useRef<HTMLDivElement>(null);
  const showsList = !isNarrow || isListed;
  const showsSection = !isNarrow || !isListed;
  const group = groups.find(({ sections }) => sections.some(({ id }) => id === section))!;
  const { title, savesItself } = group.sections.find(({ id }) => id === section)!;

  useBackCloses(open, onClose);
  // On top of the one before: back goes to the list first.
  useBackCloses(open && !isListed, onList);

  // What had the focus went away with the list, or with the section.
  const wasListed = React.useRef(isListed);
  React.useEffect(() => {
    if (isNarrow && wasListed.current !== isListed) {
      content.current?.querySelector<HTMLElement>(isListed ? `[data-section="${section}"]` : '[data-back]')?.focus();
    }
    wasListed.current = isListed;
  }, [isListed]);

  return (
    <Dialog.Root
      open={open}
      onOpenChange={details => { if (!details.open) onClose(); }}
      // The first Escape empties the search, and the next one closes the settings.
      onEscapeKeyDown={e => {
        const field = e.target as HTMLInputElement;
        if (field.type === 'search' && field.value) e.preventDefault();
      }}
      // The search field would bring up the keyboard of a phone.
      initialFocusEl={isTouch ? () => content.current : undefined}
    >
      <Dialog.Backdrop />
      <Dialog.Positioner>
        <Dialog.Content
          ref={content}
          {...fullScreenBelowMd}
          flexDirection="row"
          minWidth={0}
          overflow="hidden"
          maxWidth={{ mdDown: '100dvw', md: '55rem' }}
          // The same for each section, so that the list stays where it is.
          height={{ md: 'min(43rem, calc(100dvh - 4rem))' }}
          marginBlock={{ mdDown: 0, md: '2rem' }}
        >
          {showsList && (
            <Flex
              direction="column"
              gap={1}
              flex={{ base: '1', md: '0 0 16rem' }}
              minWidth={0}
              padding={{ base: 4, md: 3 }}
              borderInlineEnd={{ md: '1px solid' }}
              borderColor={{ md: 'separator.divider' }}
              background={{ md: 'background.basement' }}
            >
              <Flex align="center" gap={2} minHeight="44px" marginInlineStart={{ mdDown: -2 }} paddingInline={{ md: 3 }}>
                {isNarrow && (
                  <Dialog.CloseTrigger asChild position="static">
                    <IconButton variant="ghost" aria-label="Close"><ArrowLeftIcon /></IconButton>
                  </Dialog.CloseTrigger>
                )}
                <Dialog.Title fontSize="lg">Settings</Dialog.Title>
              </Flex>
              <SectionList groups={groups} current={isNarrow ? undefined : section} onSection={onSection} />
            </Flex>
          )}
          {showsSection && (
            <Flex direction="column" flex={1} minWidth={0}>
              <Flex align="center" gap={2} flexShrink={0} minHeight="44px" paddingInline={{ base: 2, md: 7 }} paddingTop={{ base: 4, md: 5 }}>
                {isNarrow && (
                  <>
                    <IconButton variant="ghost" aria-label="All settings" data-back onClick={onList}><ArrowLeftIcon /></IconButton>
                    <VisuallyHidden><Dialog.Title>Settings</Dialog.Title></VisuallyHidden>
                  </>
                )}
                <Heading as="h3" size="lg" flex={1} minWidth={0}>{title}</Heading>
                <OutcomeNote outcome={outcome} />
                {!isNarrow && (
                  <Dialog.CloseTrigger asChild position="static">
                    <IconButton variant="ghost" size="sm" aria-label="Close"><XmarkIcon /></IconButton>
                  </Dialog.CloseTrigger>
                )}
              </Flex>
              {/* A new element for each section, so that it starts at its top. */}
              <Box
                key={section}
                as="section"
                aria-label={title}
                flex={1}
                minWidth={0}
                overflowY="auto"
                overflowX="hidden"
                paddingInline={{ base: 5, md: 7 }}
                paddingBottom={10}
              >
                <Text color="foreground.secondary" fontSize="sm">
                  {group.affects}{savesItself && ' Changes are saved at once.'}
                </Text>
                {children}
              </Box>
            </Flex>
          )}
        </Dialog.Content>
      </Dialog.Positioner>
    </Dialog.Root>
  );
};
