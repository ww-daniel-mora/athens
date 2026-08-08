import React from 'react';
import { withErrorBoundary } from 'react-error-boundary';
import { keyframes } from '@emotion/react';

import {
  Dialog,
  CloseButton,
  Center,
  Flex,
  Box,
  ButtonGroup,
  Text,
  Button
} from '@chakra-ui/react';

import { HexColorPicker } from "react-colorful";
import { SimpleAvatar as Avatar } from '@/utils/SimpleAvatar';

const pulse = keyframes`
  from {
    transform: translate(-50%, -50%) scale(1) ;
  } to {
    transform: translate(-50%, -50%) scale(1.08);
  }
`;

const ColorPickerWrap = ({ children }) => {
  return (<Box
    css={{
      // All three keys were missing `&` (see AllPagesTable.tsx's
      // columnWidthCss for the mechanism) - the color picker fell back
      // to react-colorful's own default vertical layout (a large square
      // saturation panel + full-width hue bar) instead of the intended
      // compact horizontal strip.
      "& .react-colorful": {
        width: "8.5rem",
        height: "3rem",
        gap: "1rem",
        margin: "-0.25rem 0 1rem",
        flexDirection: "row",
      },
      "& .react-colorful > *": {
        borderRadius: "0.5rem",
        height: "100%",
        flex: "0 0 4rem",
      },
      "& .react-colorful__saturation": {
        borderBottom: 0
      },
      "& .react-colorful__interactive:focus .react-colorful__pointer": {
        animation: `${pulse} 0.5s infinite alternate ease-in-out`
      },
    }}
  >
    {children}
  </Box>)
};

const Inputs = ({ children }) => {
  return (<Flex gap="2rem" align="flex-start" justifyContent="center">
    {children}
  </Flex>)
}

interface ProfileSettingsDialogProps {
  person: Person;
  isOpen: boolean;
  onClose: () => void;
  onUpdatePerson: (person: Person) => void;
}
/**
 * Dialog for modifying the current user's color. Username is not editable
 * here - it's the account's real, server-verified display-name (locked
 * server-side as of the account-identity work; see docs/AUTH_DESIGN.md),
 * not a locally-chosen presence nickname.
 */
export const _ProfileSettingsDialog = ({
  person,
  onClose: handleClose,
  onUpdatePerson: handleUpdatePerson,
  isOpen,
}: ProfileSettingsDialogProps) => {
  const [editingColor, setEditingColor] = React.useState<string>(person.color || '#0071DB');

  return (
    <Dialog.Root
      open={isOpen}
      onOpenChange={(details) => { if (!details.open) handleClose(); }}
    >
      <Dialog.Backdrop />
      <Dialog.Positioner>
        <Dialog.Content>
          <Dialog.Header>
            Change how you appear to others
          </Dialog.Header>
          <Dialog.CloseTrigger asChild>
            <CloseButton />
          </Dialog.CloseTrigger>
          <Dialog.Body>
            <Center
              padding="2rem"
              display="flex"
              flexDirection="column"
            >
              <Avatar
                name={person.username}
                bg={editingColor}
              />
              <Text>{person.username}</Text>
            </Center>
            <Inputs>
              <ColorPickerWrap>
                <HexColorPicker color={editingColor} onChange={setEditingColor} />
              </ColorPickerWrap>
            </Inputs>
          </Dialog.Body>
          <Dialog.Footer
            borderTop="1px solid"
            borderColor="separator.divider"
          >
            <ButtonGroup>
              <Button onClick={handleClose}>Cancel</Button>
              <Button onClick={() => handleUpdatePerson({ ...person, color: editingColor })}>Apply changes</Button>
            </ButtonGroup>
          </Dialog.Footer>
        </Dialog.Content>
      </Dialog.Positioner>
    </Dialog.Root>
  )
}

export const ProfileSettingsDialog = withErrorBoundary(_ProfileSettingsDialog, { fallback: null });
