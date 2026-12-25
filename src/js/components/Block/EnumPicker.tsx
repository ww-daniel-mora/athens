import * as React from 'react';
import { Combobox, Portal, createListCollection } from '@chakra-ui/react';
import { useCombobox } from '@ark-ui/react/combobox';

export interface EnumPickerProps {
  value: string;
  options: string[];
  onSelectExisting: (label: string) => void;
  onCreateNew?: (label: string) => void;
  onCommit?: () => void;
  placeholder?: string;
  id?: string;
  // Status/priority (the original use of this component) let you type a
  // new value that doesn't exist yet and creates it - a real, useful
  // Gmail-labels-style affordance for those. Assignee reuses the same
  // combobox for its filtering/keyboard handling but must NOT do this:
  // there's no such thing as "create a new user" from a task's assignee
  // field. Default true keeps status/priority's existing behavior
  // unchanged; assignee passes false.
  creatable?: boolean;
}

// Shared by status and priority (see athens.types.tasks.shared - both go
// through the identical :property/enum mechanism, just a different
// property key) - a Gmail-labels-style "pick an existing value or type a
// new one to create it" combobox. Also reused (creatable=false) by the
// assignee field, which needs the same search-as-you-type filtering over
// a fixed list but must never let a typed value that isn't a real user
// become the selection.
export const EnumPicker = (props: EnumPickerProps) => {
  const { value, options, onSelectExisting, onCreateNew, onCommit, placeholder, id, creatable = true } = props;
  const [inputValue, setInputValue] = React.useState(value ?? '');
  // What the user typed since the list opened. Not the same as inputValue,
  // which starts as the current value: filtering by that would open the list
  // with every other option hidden.
  const [typed, setTyped] = React.useState('');
  const inputRef = React.useRef<HTMLInputElement>(null);

  React.useEffect(() => {
    setInputValue(value ?? '');
  }, [value]);

  // Ark/Zag's combobox machine manages selection and keyboard state only -
  // confirmed against @zag-js/combobox's own type definitions, it has no
  // filter option at all. It renders whatever `collection` it's given
  // as-is; narrowing that collection by the typed input is entirely the
  // consumer's job. Without this, "search-as-you-type" was never actually
  // filtering anything - confirmed live: every option (including
  // "Unassigned") stayed visible regardless of what was typed.
  const filteredOptions = React.useMemo(() => {
    const needle = typed.trim().toLowerCase();
    if (!needle) return options;
    return options.filter((option) => option.toLowerCase().includes(needle));
  }, [options, typed]);

  const collection = React.useMemo(
    () => createListCollection({ items: filteredOptions }),
    [filteredOptions]
  );

  const api = useCombobox({
    collection,
    value: value ? [value] : [],
    inputValue,
    // Only status/priority may keep a typed value that matches nothing -
    // that's what "create new" means. Assignee (creatable=false) must
    // revert to the last real selection if the input doesn't match a
    // real user when the field closes.
    allowCustomValue: creatable,
    // Default false - clicking the field should show existing options
    // immediately, like a normal picker, not require typing first.
    openOnClick: true,
    onInputValueChange: (details) => {
      setInputValue(details.inputValue);
      setTyped(details.reason === 'input-change' ? details.inputValue : '');
    },
    onOpenChange: (details) => {
      if (!details.open) setTyped('');
    },
    onValueChange: (details) => {
      const selected = details.value[0];
      if (selected == null) return;
      if (options.includes(selected)) {
        onSelectExisting(selected);
      } else if (creatable) {
        onCreateNew?.(selected);
      }
      // This runs inside the combobox's flushSync, where nothing else can
      // render. After it, a commit can replace the field and focus the next one
      // at once, and the combobox has no field left to take the focus back to.
      if (onCommit) queueMicrotask(onCommit);
    },
  });

  // Typing replaces the current value instead of adding to it. This waits for
  // the list to be open because the combobox itself moves the caret to the end
  // as part of opening, after it has called onOpenChange.
  React.useEffect(() => {
    if (!api.open) return undefined;
    const frame = requestAnimationFrame(() => {
      const input = inputRef.current;
      if (input && input === document.activeElement && input.value === value) input.select();
    });
    return () => cancelAnimationFrame(frame);
  }, [api.open, value]);

  // Zag's allowCustomValue only stops the input from being reverted on
  // close - it does NOT auto-commit a typed custom value as the combobox's
  // value when Enter is pressed with nothing highlighted (confirmed against
  // combobox.machine.mjs's INPUT.ENTER transitions: selectHighlightedItem
  // is a no-op without a highlighted item). Commit it ourselves via the
  // exposed imperative API, capture-phase so this runs before Zag's own
  // Enter handling, and stop propagation so the two paths don't double-fire.
  // Not creatable: skip this entirely - Enter with nothing highlighted
  // should do nothing, not force-commit unmatched typed text as if it were
  // a real user.
  const handleKeyDownCapture = (e: React.KeyboardEvent) => {
    if (!creatable) return;
    if (e.key !== 'Enter' || api.highlightedValue) return;
    const trimmed = inputValue.trim();
    if (!trimmed) return;
    // The commit may focus another field before this key press ends.
    e.preventDefault();
    e.stopPropagation();
    api.setValue([trimmed]);
  };

  return (
    <Combobox.RootProvider value={api} id={id}>
      <Combobox.Control onKeyDownCapture={handleKeyDownCapture}>
        <Combobox.Input ref={inputRef} placeholder={placeholder} enterKeyHint="done" />
      </Combobox.Control>
      <Portal>
        <Combobox.Positioner>
          <Combobox.Content>
            <Combobox.Empty>
              {creatable
                ? (inputValue.trim() ? `Create "${inputValue.trim()}"` : 'No options')
                : 'No matches'}
            </Combobox.Empty>
            {filteredOptions.map((option) => (
              <Combobox.Item key={option} item={option}>
                <Combobox.ItemText>{option}</Combobox.ItemText>
              </Combobox.Item>
            ))}
          </Combobox.Content>
        </Combobox.Positioner>
      </Portal>
    </Combobox.RootProvider>
  );
};
