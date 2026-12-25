import React from 'react';
import { Portal, Dialog, Button, ButtonGroup } from "@chakra-ui/react"
import { BackCloses } from '@/Layout/BackCloses';
import { sheetContent, sheetPositioner } from '@/utils/bottomSheet';

// v3 has no separate AlertDialog family - it's folded into Dialog with role="alertdialog", and
// v2's leastDestructiveRef (a ref object) becomes initialFocusEl (a () => element getter, see
// @zag-js/dialog's DialogProps) - useDisclosure's defaultIsOpen sync dance is also gone, since
// v3's Dialog.Root just takes open/onOpenChange directly (isOpen here is already externally
// controlled by the caller, same as before).
export const Confirmation = ({
  isOpen,
  title,
  message,
  onConfirm,
  cancelText,
  confirmText,
  onClose
}) => {
  const cancelRef = React.useRef();

  return (<>
    <BackCloses open={isOpen} onClose={onClose} />
    <Dialog.Root
    role="alertdialog"
    open={isOpen}
    initialFocusEl={() => cancelRef.current}
    onOpenChange={(details) => { if (!details.open) onClose(); }}
  >
    <Portal>
      <Dialog.Backdrop />
      <Dialog.Positioner {...sheetPositioner}>
        <Dialog.Content {...sheetContent}>
          {title &&
            <Dialog.Header fontSize='lg' fontWeight='semibold'>
              {title}
            </Dialog.Header>
          }
          {message && <Dialog.Body>
            {message}
          </Dialog.Body>}
          <Dialog.Footer>
            <ButtonGroup>
              <Button
                ref={cancelRef}
                onClick={onClose}>
                {cancelText || 'Cancel'}
              </Button>
              <Button
                colorPalette="highlight"
                onClick={() => {
                  onConfirm();
                  onClose()
                }}>
                {confirmText || 'Confirm'}
              </Button>
            </ButtonGroup>
          </Dialog.Footer>
        </Dialog.Content>
      </Dialog.Positioner>
    </Portal>
  </Dialog.Root>
  </>);
}
