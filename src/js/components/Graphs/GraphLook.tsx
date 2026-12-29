import * as React from 'react';
import { Field, Flex, Text } from '@chakra-ui/react';
import { SavedInput } from '@/SettingsShell/SavedInput';
import { GraphColors, GraphColorsProps } from './GraphColors';
import { LONGEST_NAME } from './GraphForm';
import { GraphTile } from './GraphTile';

export interface GraphLookProps extends Pick<GraphColorsProps, 'colors' | 'color'> {
  name: string;
  /** Whether you may change it. */
  isOwner: boolean;
  onName: (name: string) => void;
  onColor: GraphColorsProps['onChange'];
}

/** The name and the color of a graph. Each change is made at once. */
export const GraphLook = ({ name, color, colors, isOwner, onName, onColor }: GraphLookProps) => isOwner
  ? (
    <Flex direction="column" gap={5}>
      <Field.Root>
        <Field.Label>Name</Field.Label>
        <SavedInput value={name} maxLength={LONGEST_NAME} onSave={onName} />
      </Field.Root>
      <GraphColors colors={colors} color={color} onChange={onColor} />
    </Flex>
  )
  : (
    <>
      <Flex align="center" gap={3} minHeight="44px">
        <GraphTile name={name} color={color} />
        <Text fontWeight="medium" minWidth={0} overflowWrap="anywhere">{name}</Text>
      </Flex>
      <Text color="foreground.secondary" fontSize="sm">Only an owner can change the name and the color.</Text>
    </>
  );
