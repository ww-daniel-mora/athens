import * as React from 'react';
import { Combobox, Portal, createListCollection } from '@chakra-ui/react';
import { useCombobox } from '@ark-ui/react/combobox';

export interface EnumPickerProps {
  value: string;
  options: string[];
  // What to call an option, when its value is not the words for it. Only for a picker
  // that is not `creatable`.
  labels?: Record<string, string>;
  onSelectExisting: (label: string) => void;
  onCreateNew?: (label: string) => void;
  // The person has decided, also when it is for the value that is there already.
  onCommit?: () => void;
  placeholder?: string;
  id?: string;
  // Whether typing a value that is not in the list makes it. The default is true.
  creatable?: boolean;
}

// A combobox that picks an existing value or, when `creatable`, makes a new one
// from what is typed.
export const EnumPicker = (props: EnumPickerProps) => {
  const { value, options, onSelectExisting, onCreateNew, onCommit, placeholder, id, creatable = true, labels } = props;
  const labelOf = (option: string) => labels?.[option] ?? option;
  const valueLabel = labelOf(value ?? '');
  const [inputValue, setInputValue] = React.useState(valueLabel);
  // What the user typed since the list opened. It lasts until the next opening: a list
  // that shows every option while it closes covers what is being pressed.
  // Not the same as inputValue, which starts as the current value: filtering by that
  // would open the list with every other option hidden.
  const [typed, setTyped] = React.useState('');
  const inputRef = React.useRef<HTMLInputElement>(null);

  React.useEffect(() => {
    setInputValue(valueLabel);
  }, [valueLabel]);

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
    return options.filter((option) => labelOf(option).toLowerCase().includes(needle));
  }, [options, typed, labels]);

  const collection = React.useMemo(
    () => createListCollection({ items: filteredOptions, itemToString: labelOf, itemToValue: (option) => option }),
    [filteredOptions, labels]
  );

  // Commits run inside the combobox's flushSync, where nothing else can render.
  // After it, a commit can replace the field and focus the next one at once, and
  // the combobox has no field left to take the focus back to.
  const commit = () => {
    if (onCommit) queueMicrotask(onCommit);
  };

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
      if (details.open && details.reason !== 'input-change') setTyped('');
    },
    onValueChange: (details) => {
      const selected = details.value[0];
      if (selected == null) return;
      if (options.includes(selected)) {
        onSelectExisting(selected);
      } else if (creatable) {
        onCreateNew?.(selected);
      }
      commit();
    },
    // Picking the same value again is no change of value.
    onSelect: (details) => {
      if (details.itemValue === value) commit();
    },
  });

  // Typing replaces the current value instead of adding to it. This waits for
  // the list to be open because the combobox itself moves the caret to the end
  // as part of opening, after it has called onOpenChange.
  React.useEffect(() => {
    if (!api.open) return undefined;
    const frame = requestAnimationFrame(() => {
      const input = inputRef.current;
      if (input && input === document.activeElement && input.value === valueLabel) input.select();
    });
    return () => cancelAnimationFrame(frame);
  }, [api.open, valueLabel]);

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
    if (trimmed === value) commit();
    else api.setValue([trimmed]);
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
                <Combobox.ItemText>{labelOf(option)}</Combobox.ItemText>
              </Combobox.Item>
            ))}
          </Combobox.Content>
        </Combobox.Positioner>
      </Portal>
    </Combobox.RootProvider>
  );
};
