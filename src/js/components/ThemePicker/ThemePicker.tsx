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

const Line = (props) => <Box height="3px" borderRadius="1px" {...props} />;

/** Athens in small: the menu with the open row, a page with its title, and a button. */
const Picture = ({ style }: { style: ThemeChoice['style'] }) => (
  <Flex
    aria-hidden
    style={style as React.CSSProperties}
    height="4.75rem"
    overflow="hidden"
    css={{ backgroundColor: 'var(--athens-page)', backgroundImage: 'var(--athens-page-image)' }}
  >
    <Flex
      direction="column"
      justifyContent="center"
      gap="5px"
      width="38%"
      paddingStart="6px"
      css={{
        backgroundColor: 'var(--athens-menu)',
        backgroundImage: 'var(--athens-menu-image)',
        boxShadow: 'var(--athens-menu-edge)',
      }}
    >
      <Line width="60%" bg="var(--athens-menu-text-quiet)" marginStart="5px" />
      <Flex
        alignItems="center"
        height="14px"
        paddingStart="5px"
        css={{
          background: 'var(--athens-current)',
          boxShadow: 'var(--athens-current-shadow)',
          borderRadius: 'var(--athens-current-corner)',
          marginInlineEnd: 'min(var(--athens-current-end), 5px)',
        }}
      >
        <Line width="70%" bg="var(--athens-current-text)" />
      </Flex>
      <Line width="45%" bg="var(--athens-menu-text-quiet)" marginStart="5px" />
    </Flex>
    <Flex direction="column" justifyContent="center" gap="5px" flex="1" paddingInline="10px" minWidth={0}>
      <Box
        fontSize="1.25rem"
        lineHeight="1.2"
        css={{
          color: 'var(--athens-text)',
          fontFamily: 'var(--athens-font-title)',
          fontWeight: 'var(--athens-title-weight)',
          letterSpacing: 'var(--athens-title-spacing)',
          fontVariationSettings: 'var(--athens-title-variation)',
        }}
      >
        Aa
      </Box>
      <Line width="85%" bg="var(--athens-text-quiet)" />
      <Flex gap="4px" alignItems="center">
        <Line width="35%" bg="var(--athens-link)" />
        <Box
          width="18px"
          height="9px"
          css={{
            backgroundColor: 'var(--athens-accent)',
            backgroundImage: 'var(--athens-button-image)',
            borderRadius: 'min(var(--athens-corner-small), 3px)',
          }}
        />
      </Flex>
    </Flex>
  </Flex>
);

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
