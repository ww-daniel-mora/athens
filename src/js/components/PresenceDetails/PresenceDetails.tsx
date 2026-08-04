import React from "react";

import { withErrorBoundary } from 'react-error-boundary';
import { VStack, Text, HStack, AvatarGroup, Menu, MenuItem, Button, Portal } from '@chakra-ui/react';
import { ProfileSettingsDialog } from "@/ProfileSettingsDialog";
import { SimpleTooltip } from '@/utils/SimpleTooltip';
import { SimpleAvatar as Avatar } from '@/utils/SimpleAvatar';

type PersonWithPresence = Person & {
  pageTitle?: string,
  pageUid?: string
  blockUid?: string
}

export interface PresenceDetailsProps {
  hostAddress: HostAddress;
  currentUser?: PersonWithPresence;
  currentPageMembers: PersonWithPresence[];
  differentPageMembers: PersonWithPresence[];
  handleUpdateProfile(person: Person): void;
  handleCopyHostAddress(hostAddress: HostAddress): void;
  handleCopyPermalink?(): void;
  handlePressMember(person: PersonWithPresence): void;
  connectionStatus: ConnectionStatus;
  defaultOpen?: boolean;
}
interface ConnectionButtonProps {
  connectionStatus: ConnectionStatus;
  showablePersons: PersonWithPresence[];
  currentUser: PersonWithPresence;
}

const ConnectionButton = React.forwardRef((props: ConnectionButtonProps, ref) => {
  // v3's Menu.Trigger (wrapped around this component with asChild, see below) clones its own
  // props (onClick/aria-*/data-state) onto its child - ...rest here is what carries those
  // through to the real <button>, since v2's <Button as={MenuButton}> composition (which needed
  // no such forwarding) has no v3 equivalent.
  const { showablePersons, currentUser, ...rest } = props;
  return (
    <SimpleTooltip label={`${showablePersons.length} member${showablePersons.length === 1 ? '' : 's'} online`}>
      <Button
        ref={ref as any}
        size="sm"
        bg="transparent"
        borderRadius="full"
        px={1}
        _hover={{
          bg: "background.upper",
        }}
        {...rest}
        data-testid="presence-avatars"
      >
        {currentUser && (
          <HStack>
            <Avatar
              name={currentUser.username}
              bg={currentUser.color}
              size="xs"
            />
            <AvatarGroup size="xs" max={5}>
              {showablePersons.map((member) => (
                <Avatar
                  key={member.personId}
                  name={member.username}
                  bg={member.color} />
              ))}
            </AvatarGroup>
          </HStack>
        )}
      </Button>
    </SimpleTooltip>
  )
});


export const PresenceDetails = withErrorBoundary((props: PresenceDetailsProps) => {
  const {
    hostAddress,
    currentUser,
    currentPageMembers,
    differentPageMembers,
    handleCopyHostAddress,
    handleCopyPermalink,
    handlePressMember,
    handleUpdateProfile,
    connectionStatus,
  } = props;
  const otherPersons = [...currentPageMembers, ...differentPageMembers];
  const showablePersons = otherPersons.length > 0 ? otherPersons : [currentUser];
  const [shouldShowProfileSettings, setShouldShowProfileSettings] = React.useState(false);

  return connectionStatus === "local" ? (
    <></>
  ) : (
    <>
      <Menu.Root positioning={{ placement: "bottom-end" }} size="sm">
        <Menu.Trigger asChild>
          <ConnectionButton
            connectionStatus={connectionStatus}
            showablePersons={showablePersons}
            currentUser={currentUser}
          />
        </Menu.Trigger>
        <Portal>
          <Menu.Positioner>
            <Menu.Content>
              <>
                {hostAddress && (
                  <>
                    <Menu.Item value="copy-workspace-link" onClick={() => handleCopyHostAddress(hostAddress)}>
                      Copy link to workspace
                    </Menu.Item>
                    {handleCopyPermalink && <Menu.Item value="copy-page-link" onClick={() => handleCopyPermalink()}>
                      Copy link to page
                    </Menu.Item>}
                  </>
                )}

                {currentUser && (
                  <>
                    <Menu.Separator />
                    <Menu.Item value="edit-appearance" onClick={() => setShouldShowProfileSettings(true)}>
                      <Avatar
                        size="xs"
                        marginBlock={-1}
                        name={currentUser.username}
                        bg={currentUser.color}
                      />
                      Edit appearance
                    </Menu.Item>
                  </>
                )}

                {currentPageMembers.length > 0 && (
                  <>
                    <Menu.Separator />
                    <Menu.ItemGroup>
                      <Menu.ItemGroupLabel>On this page</Menu.ItemGroupLabel>
                      {currentPageMembers.map((member) => {
                        return (
                          <Menu.Item
                            onClick={() => handlePressMember(member)}
                            key={member.personId}
                            value={member.personId}
                          >
                            <Avatar
                              size="xs"
                              marginBlock={-1}
                              name={member.username}
                              bg={member.color}
                            />
                            <Text maxWidth="10em">{member.username}</Text>
                          </Menu.Item>
                        )
                      })}
                    </Menu.ItemGroup>
                  </>
                )}

                {differentPageMembers.length > 0 && (
                  <>
                    <Menu.Separator />
                    <Menu.ItemGroup>
                      {differentPageMembers.map((member) => (
                        <Menu.Item
                          onClick={() => handlePressMember(member)}
                          disabled={!member.pageTitle}
                          key={member.personId}
                          value={member.personId}
                        >
                          <Avatar
                            marginBlock={-1}
                            size="xs"
                            name={member.username}
                            bg={member.color}
                          />
                          <VStack align="stretch" gap={0}>
                            <Text maxWidth="10em">{member.username}</Text>
                            <Text maxWidth="10em" color="foreground.secondary">{member.pageTitle}</Text>
                          </VStack>
                        </Menu.Item>
                      ))}
                    </Menu.ItemGroup>
                  </>
                )}
              </>
            </Menu.Content>
          </Menu.Positioner>
        </Portal>
      </Menu.Root>

      <ProfileSettingsDialog
        person={{ ...currentUser }}
        isOpen={shouldShowProfileSettings}
        onClose={() => setShouldShowProfileSettings(false)}
        onUpdatePerson={(person) => {
          handleUpdateProfile(person);
          setShouldShowProfileSettings(false)
        }}
      />
    </>
  );
}, { fallback: <></> });
