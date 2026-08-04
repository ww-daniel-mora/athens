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
  Field,
  Input,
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
 * Dialog for modifying the current user's username and color
 */
export const _ProfileSettingsDialog = ({
  person,
  onClose: handleClose,
  onUpdatePerson: handleUpdatePerson,
  isOpen,
}: ProfileSettingsDialogProps) => {
  const [editingUsername, setEditingUsername] = React.useState<string>(person.username || '');
  const [editingColor, setEditingColor] = React.useState<string>(person.color || '#0071DB');
  const [isValidUsername, setIsValidUsername] = React.useState<boolean>(!!editingUsername);

  const handleChangeUsername = (e: React.ChangeEvent<HTMLInputElement>) => {
    const attempt = e.target.value.trim();
    setEditingUsername(attempt);
    setIsValidUsername(attempt.length > 1);
  }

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
                name={isValidUsername ? editingUsername : person.username}
                bg={editingColor}
              />
              <Text>{isValidUsername ? editingUsername : person.username}</Text>
            </Center>
            <Inputs>
              <ColorPickerWrap>
                <HexColorPicker color={editingColor} onChange={setEditingColor} />
              </ColorPickerWrap>
              <Field.Root>
                <Input
                  required
                  className={!isValidUsername ? 'is-invalid' : ''}
                  type="name"
                  defaultValue={editingUsername}
                  onChange={handleChangeUsername}
                />
                <Field.HelperText
                  style={{ opacity: isValidUsername ? 0 : 1 }}
                >At least 2 characters
                </Field.HelperText>
              </Field.Root>
            </Inputs>
          </Dialog.Body>
          <Dialog.Footer
            borderTop="1px solid"
            borderColor="separator.divider"
          >
            <ButtonGroup>
              <Button onClick={handleClose}>Cancel</Button>
              <Button disabled={!isValidUsername} onClick={() => handleUpdatePerson({ ...person, username: editingUsername, color: editingColor })}>Apply changes</Button>
            </ButtonGroup>
          </Dialog.Footer>
        </Dialog.Content>
      </Dialog.Positioner>
    </Dialog.Root>
  )
}

export const ProfileSettingsDialog = withErrorBoundary(_ProfileSettingsDialog, { fallback: null });
