import React from 'react';
import { ContextMenuContext } from '@/App/ContextMenuContext';
import { Button, Flex, FlexProps, IconButton, Menu, MenuItemGroup, MenuRadioItem, MenuRadioItemGroup, Portal } from '@chakra-ui/react';
import { ArrowRightVariableIcon, CheckmarkVariableIcon, ChevronDownVariableIcon, PauseVariableIcon, SquareIcon, XmarkVariableIcon } from '@/Icons/Icons';
import { AnimatePresence, HTMLMotionProps, motion } from 'framer-motion';

interface TaskboxProps extends FlexProps {
  status: string;
  onChange: (status: string) => void;
  options: string[];
  // Independent from isEditable below: isEditable governs whether the
  // checkbox itself responds to a click (a plain Done/To Do toggle,
  // regardless of how many statuses exist) - showStatusMenu additionally
  // governs whether the chevron/dropdown exposing the *rest* of the status
  // vocabulary (Doing/Blocked/Cancelled/...) ever renders at all. Defaults
  // true so every existing caller keeps today's behavior; callers gating
  // the :tasks feature flag pass false to keep the simple checkbox toggle
  // working while hiding the multi-status picker.
  showStatusMenu?: boolean;
  // A typed block's checkbox (ADR-0008) toggles between its own choice
  // property's complete value and a not-complete value, not the built-in
  // "Done"/"To Do" labels. When completeValue is given, it alone decides
  // what counts as done.
  completeValue?: string;
  incompleteValue?: string;
}

// Safe today only because this object has no top-level `transition` key -
// Chakra's style layer treats `transition` as a CSS style prop and
// silently corrupts the rest of the style resolution when it collides with
// framer-motion's own `transition` (confirmed live twice this project, see
// FieldSlot.tsx/AnimatedTaskRow.tsx and
// chakra-ui/chakra-ui#2538/#5883/#7062). Don't add one here - if this needs
// its own transition timing later, switch to a plain motion.div instead of
// adding `transition=` to a Chakra `as={motion.div}` element.
const STATUS_ICON_PROPS: FlexProps & HTMLMotionProps<"div"> = {
  as: motion.div,
  position: 'absolute',
  inset: 0,
  css: {
    // Missing `&` meant this generated no CSS at all (see
    // AllPagesTable.tsx's columnWidthCss for the mechanism).
    "& svg": {
      height: "100%",
      width: "100%",
    },
    "& path": {
      strokeWidth: 1.5
    }
  },
  initial: {
    opacity: 0,
    transform: 'translateX(100%)',
  },
  animate: {
    opacity: 1,
    transform: 'translateX(0%)',
  },
  exit: {
    opacity: 0,
    transform: 'translateX(-100%)',
  },
}

const STATUS = {
  "To Do": {
    icon: <SquareIcon />,
    color: "info",
    text: "To Do",
    isDone: false,
  },
  "Doing": {
    icon: <ArrowRightVariableIcon />,
    color: "warning",
    text: "Doing",
    isDone: false,
  },
  "Blocked": {
    icon: <PauseVariableIcon />,
    color: "error",
    text: "Blocked",
    isDone: false,
  },
  "Done": {
    icon: <CheckmarkVariableIcon />,
    color: "success",
    text: "Done",
    isDone: true,
  },
  "Cancelled": {
    icon: <XmarkVariableIcon />,
    color: "foreground.secondary",
    text: "Cancelled",
    isDone: true,
  },
}

// Statuses are user-creatable (see athens.types.tasks.shared/create-enum-value!) -
// any label outside the built-in set above needs a safe default so an
// unrecognized status renders instead of throwing on STATUS[status].icon etc.
const DEFAULT_STATUS = {
  icon: <SquareIcon />,
  color: "foreground.secondary",
  text: "",
  isDone: false,
}

const statusInfo = (status: string) => STATUS[status] ?? { ...DEFAULT_STATUS, text: status };

export const Taskbox = (props: TaskboxProps) => {
  const { status: initialStatus, options, onChange, showStatusMenu = true, completeValue, incompleteValue, ...flexProps } = props;
  const { addToContextMenu, getIsMenuOpen } = React.useContext(ContextMenuContext);

  const doneLabel = completeValue ?? 'Done';
  const todoLabel = incompleteValue ?? 'To Do';
  const isDone = (s: string) => completeValue !== undefined ? s === completeValue : statusInfo(s).isDone;
  // For a typed block, an unset choice is shown as unset, not as "To Do".
  const fallbackStatus = completeValue !== undefined ? (initialStatus || '') : 'To Do';

  const [status, setStatus] = React.useState(initialStatus || fallbackStatus);

  React.useEffect(() => {
    setStatus(initialStatus || fallbackStatus);
  }, [initialStatus, fallbackStatus]);

  const info = isDone(status) && completeValue !== undefined
    ? { ...statusInfo(status), isDone: true, color: STATUS[status]?.color ?? 'success', icon: STATUS[status]?.icon ?? <CheckmarkVariableIcon /> }
    : { ...statusInfo(status), isDone: isDone(status) };

  const isEditable = options?.length > 1;
  const menuAvailable = isEditable && showStatusMenu;

  const ref = React.useRef(null);
  const isMenuOpen = getIsMenuOpen(ref);

  const StatusMenu = () => {
    if (!menuAvailable) {
      return null;
    }

    return (
      <MenuItemGroup>
        <MenuRadioItemGroup
          value={status}
          onValueChange={(details) => {
            onChange(details.value)
            setStatus(details.value);
          }}>
          {options.map((option) => {
            return (<MenuRadioItem
              key={option}
              value={option}
              css={{
                // The inner ".chakra-menu__icon-wrapper" key needs its own
                // `&` too, not just the outer &:hover - a nested key
                // without one isn't recognized as a selector at any
                // level, not just the top one (see Anchor.tsx's
                // three-level-nesting bug for the worst-case version of
                // this same mistake).
                "&:hover:not([aria-checked='true']) .chakra-menu__icon-wrapper": {
                  opacity: 0.5
                },
              }}
            >
              {statusInfo(option).icon}
              {option}
            </MenuRadioItem>)
          })}
        </MenuRadioItemGroup>
      </MenuItemGroup>
    );
  }

  return <Flex
    display="inline-flex"
    ref={ref}
    gap={0.5}
    borderRadius="sm"
    alignItems="center"
    height={6}
    bg={isMenuOpen ? "interaction.surface.hover" : "interaction.surface"}
    justifyContent="center"
    onContextMenu={(event) => {
      if (menuAvailable) {
        addToContextMenu({ event, ref, component: StatusMenu, anchorEl: ref, isExclusive: true });
      }
    }}
    {...flexProps}
  >
    <Button
      size="sm"
      disabled={!isEditable}
      opacity={1}
      borderRadius="sm"
      variant="ghost"
      p={0}
      minWidth={6}
      boxSize={6}
      flex="0 0 auto"
      justifyContent="center"
      _disabled={{
        cursor: "default"
      }}
      _hover={{}}
      _active={{}}
      onClick={() => {
        {
          if (isEditable) {
            if (info.isDone) {
              setStatus(todoLabel);
              onChange(todoLabel)
            } else {
              setStatus(doneLabel);
              onChange(doneLabel)
            }
          }
        }
      }}
      aria-label={completeValue !== undefined
        ? `Mark ${info.isDone ? 'not complete' : 'complete'}; current status ${status || 'none'}`
        : `Mark task ${info.isDone ? 'to do' : 'done'}; current status ${status}`}
    >
      <Flex
        data-task-status-indicator
        boxSize={4}
        flex="0 0 auto"
        overflow="hidden"
        borderRadius="sm"
        borderWidth="2px"
        borderColor={info.color}
        justifyContent="center"
        position="relative"
        {...info.isDone ? {
          bg: info.color,
          color: "background.floor",
        } : {
          color: info.color,
          _after: {
            content: "''",
            position: "absolute",
            inset: 0,
            opacity: 0.3,
            bg: "currentColor"
          }
        }}
      >
        <AnimatePresence initial={false}>
          <Flex {...STATUS_ICON_PROPS} key={status}>{(status === 'To Do' || !status || (!info.isDone && completeValue !== undefined && !STATUS[status])) ? null : info.icon}</Flex>
        </AnimatePresence>
      </Flex>
    </Button>
    {menuAvailable && (
      <Menu.Root>
        <Menu.Trigger asChild>
          <IconButton
            size="sm"
            minWidth={6}
            height={6}
            bg="transparent"
            borderRadius="sm"
            aria-label="Edit status"
          >
            <ChevronDownVariableIcon
              boxSize={3}
              color="foreground.secondary"
              position="relative"
              top="-1px"
              css={{
                "& path": {
                  strokeWidth: 1.5
                }
              }} />
          </IconButton>
        </Menu.Trigger>
        <Portal>
          <Menu.Positioner>
            <Menu.Content><StatusMenu /></Menu.Content>
          </Menu.Positioner>
        </Portal>
      </Menu.Root>
    )}
  </Flex >
}
