import * as React from 'react';
import { Box, Button, Flex, Grid, Text, VisuallyHidden } from '@chakra-ui/react';

export interface ThemeChoice {
  id: string;
  name: string;
  /** Added in this browser. The others come with Athens. */
  isOwn: boolean;
  /** The properties of the theme, for the picture. */
  style: Record<string, string>;
}

export interface ThemePickerProps {
  themes: ThemeChoice[];
  /** The id of the theme that shows now. */
  chosen: string;
  onChoose: (id: string) => void;
  /** Gets the text and the name of a file. Returns a sentence when it cannot be added. */
  onAdd: (css: string, fileName: string) => string | null | undefined;
  onRemove: (id: string) => void;
  /** The text of the theme's file. */
  cssOf: (id: string) => string;
}

const save = (name: string, css: string) => {
  const link = document.createElement('a');
  link.href = URL.createObjectURL(new Blob([css], { type: 'text/css' }));
  link.download = `${name}.css`;
  link.click();
  URL.revokeObjectURL(link.href);
};

const Bullet = ({ children }: { children: React.ReactNode }) => (
  <Flex marginTop="var(--athens-block-gap)">
    <Box
      flex="none"
      width="1em"
      height="calc(1em * var(--athens-text-line))"
      marginInlineEnd="0.4em"
      css={{ background: 'var(--athens-bullet-color)', mask: 'var(--athens-bullet)' }}
    />
    <Box minWidth={0}>{children}</Box>
  </Flex>
);

const panel = {
  overflow: 'hidden',
  border: 'var(--athens-panel-edge) solid var(--athens-panel-edge-color)',
  borderRadius: 'var(--athens-panel-corner)',
};

const here = {
  background: 'var(--athens-current)',
  boxShadow: 'var(--athens-current-shadow)',
};

const words = {
  color: 'var(--athens-menu-text)',
  fontFamily: 'var(--athens-font-menu)',
  fontSize: '1.5rem',
  fontWeight: '600',
};

/** The menus of a theme that has them in a line at the top or in a bar at the bottom. */
const Strip = ({ isBar = false }: { isBar?: boolean }) => (
  <Flex
    {...words}
    flex="none"
    alignSelf={isBar ? 'center' : undefined}
    width={isBar ? 'var(--athens-bar-width)' : '100%'}
    justifyContent={isBar ? 'center' : 'flex-start'}
    alignItems="center"
    gap="0.75rem"
    padding="0.5rem 1.5rem"
    borderRadius={isBar ? 'var(--athens-bar-corner)' : undefined}
    css={{ background: 'var(--athens-menu-image), var(--athens-menu)' }}
  >
    {isBar ? (
      <>
        <Box>Today</Box>
        <Box boxSize="3rem" borderRadius="full" css={{ background: 'var(--athens-accent)' }} />
        <Box>Menu</Box>
      </>
    ) : (
      <>
        <Box>Today</Box>
        <Box paddingInline="0.75rem" color="var(--athens-current-text)" css={here}>Plan</Box>
        <Box>Ideas</Box>
      </>
    )}
  </Flex>
);

/** Athens at a quarter of its size: the menus where the theme has them, and a page. */
const Picture = ({ style }: { style: ThemeChoice['style'] }) => {
  const days = style['--athens-place-days'] ?? 'left';
  return (
  <Box aria-hidden height="7rem" overflow="hidden">
    <Flex
      direction={days === 'left' || days === 'menu' ? 'row' : 'column'}
      style={style as React.CSSProperties}
      width="400%"
      height="400%"
      transform="scale(0.25)"
      transformOrigin="0 0"
      padding="var(--athens-gap)"
      gap="var(--athens-gap)"
      color="var(--athens-text)"
      userSelect="none"
      css={{ background: 'var(--athens-backdrop-image), var(--athens-backdrop)' }}
    >
      {(days === 'top' || days === 'second') && <Strip />}
      {days === 'left' && <Flex
        direction="column"
        justifyContent="center"
        gap="0.5rem"
        flex="none"
        width="38%"
        paddingInline="1rem"
        {...words}
        css={{
          ...panel,
          borderImage: 'var(--athens-menu-frame)',
          background: 'var(--athens-menu-image), var(--athens-menu)',
          boxShadow: 'var(--athens-menu-edge), var(--athens-panel-shadow)',
        }}
      >
        <Box paddingInline="0.75rem">Today</Box>
        <Box
          paddingInline="0.75rem"
          paddingBlock="0.25rem"
          color="var(--athens-current-text)"
          marginInlineEnd="calc(var(--athens-current-end) - 1rem)"
          css={{
            ...here,
            borderRadius: 'var(--athens-current-corner)',
          }}
        >
          Plan
        </Box>
        <Box paddingInline="0.75rem">Ideas</Box>
      </Flex>}
      <Box
        flex="1"
        minWidth={0}
        minHeight={0}
        padding="1.5rem"
        fontFamily="var(--athens-font)"
        fontSize="calc(var(--athens-text-size) * 1.5)"
        lineHeight="var(--athens-text-line)"
        whiteSpace="nowrap"
        css={{
          ...panel,
          borderImage: 'var(--athens-page-frame)',
          background: 'var(--athens-page-image), var(--athens-page)',
          boxShadow: 'var(--athens-panel-shadow)',
        }}
      >
        <Box
          fontSize="max(var(--athens-title-size), 2rem)"
          lineHeight="1.3"
          fontFamily="var(--athens-font-title)"
          fontWeight="var(--athens-title-weight)"
          fontStyle="var(--athens-title-style)"
          letterSpacing="var(--athens-title-spacing)"
          textTransform="var(--athens-title-case)"
          textAlign="var(--athens-title-align)"
          color="var(--athens-title-color)"
          padding="var(--athens-title-padding)"
          border="var(--athens-title-edge)"
          css={{ background: 'var(--athens-title-fill)', fontVariationSettings: 'var(--athens-title-variation)' }}
        >
          Plan
        </Box>
        <Box height="var(--athens-title-rule-height)" css={{ background: 'var(--athens-title-rule)' }} />
        <Bullet>Ask the team</Bullet>
        <Bullet>
          See{' '}
          <Box
            as="span"
            color="var(--athens-link-text)"
            fontWeight="var(--athens-link-weight)"
            padding="var(--athens-link-padding)"
            borderRadius="var(--athens-link-corner)"
            textDecoration="var(--athens-link-line)"
            css={{ background: 'var(--athens-link-fill)' }}
          >
            Ideas
          </Box>
        </Bullet>
      </Box>
      {days === 'bottom' && <Strip isBar />}
    </Flex>
  </Box>
  );
};

/** Chooses how Athens looks, and takes themes from files. */
export const ThemePicker = ({ themes, chosen, onChoose, onAdd, onRemove, cssOf }: ThemePickerProps) => {
  const [problem, setProblem] = React.useState<string | null>(null);
  const file = React.useRef<HTMLInputElement>(null);
  const group = React.useId();
  const current = themes.find(({ id }) => id === chosen);

  const add = (event: React.ChangeEvent<HTMLInputElement>) => {
    const input = event.currentTarget;
    const [picked] = Array.from(input.files ?? []);
    if (!picked) return;
    picked.text().then(css => {
      // So that the same file, changed, can be picked again.
      input.value = '';
      setProblem(onAdd(css, picked.name) || null);
    });
  };

  return (
    <Flex direction="column" gap={3} minWidth={0}>
      <Grid
        role="radiogroup"
        aria-label="Theme"
        gap={2.5}
        gridTemplateColumns="repeat(auto-fill, minmax(8.5rem, 1fr))"
      >
        {themes.map(({ id, name, style }) => (
          <Box
            as="label"
            key={id}
            cursor="pointer"
            borderRadius="md"
            overflow="hidden"
            outline="1px solid"
            outlineColor="separator.border"
            _hover={{ outlineColor: 'foreground.secondary' }}
            css={{
              '&:has(:checked)': { outline: '2px solid var(--athens-text)' },
              '&:has(:focus-visible)': { boxShadow: '0 0 0 5px var(--athens-focus)' },
            }}
          >
            <VisuallyHidden asChild>
              <input
                type="radio"
                name={group}
                checked={id === chosen}
                onChange={() => { setProblem(null); onChoose(id); }}
              />
            </VisuallyHidden>
            <Picture style={style} />
            <Text
              fontSize="sm"
              fontWeight={id === chosen ? 'semibold' : 'normal'}
              px={2.5}
              py={1.5}
              borderTop="1px solid"
              borderColor="separator.divider"
              truncate
            >
              {name}
            </Text>
          </Box>
        ))}
      </Grid>
      <Flex gap={2} wrap="wrap">
        <Button size="sm" variant="outline" onClick={() => file.current?.click()}>Add a theme…</Button>
        {current && (
          <Button size="sm" variant="ghost" onClick={() => save(current.name, cssOf(current.id))}>
            Save a copy of {current.name}
          </Button>
        )}
        {current?.isOwn && (
          <Button size="sm" variant="ghost" onClick={() => onRemove(current.id)}>Remove {current.name}</Button>
        )}
        <input ref={file} type="file" accept=".css,text/css" hidden aria-label="Theme file" onChange={add} />
      </Flex>
      {problem && <Text role="alert" fontSize="sm" color="error">{problem}</Text>}
      <Text fontSize="sm" color="foreground.secondary">
        A theme is one CSS file.{' '}
        <a
          href="https://ww-daniel-mora.github.io/athens/themes/build-a-theme/"
          target="_blank"
          rel="noreferrer"
          style={{ color: 'var(--athens-link)', textDecoration: 'underline' }}
        >
          Build your own
        </a>
      </Text>
    </Flex>
  );
};
