import * as React from 'react';
import { Combobox, Portal, createListCollection } from '@chakra-ui/react';
import { useCombobox } from '@ark-ui/react/combobox';

export interface TaskEnumPickerProps {
  value: string;
  options: string[];
  onSelectExisting: (label: string) => void;
  onCreateNew: (label: string) => void;
  placeholder?: string;
  id?: string;
}

// Shared by status and priority (see athens.types.tasks.shared - both go
// through the identical :property/enum mechanism, just a different
// property key) - a Gmail-labels-style "pick an existing value or type a
// new one to create it" combobox.
export const TaskEnumPicker = (props: TaskEnumPickerProps) => {
  const { value, options, onSelectExisting, onCreateNew, placeholder, id } = props;
  const [inputValue, setInputValue] = React.useState(value ?? '');

  React.useEffect(() => {
    setInputValue(value ?? '');
  }, [value]);

  const collection = React.useMemo(
    () => createListCollection({ items: options }),
    [options]
  );

  const api = useCombobox({
    collection,
    value: value ? [value] : [],
    inputValue,
    allowCustomValue: true,
    // Default false - clicking the field should show existing options
    // immediately, like a normal picker, not require typing first.
    openOnClick: true,
    onInputValueChange: (details) => setInputValue(details.inputValue),
    onValueChange: (details) => {
      const selected = details.value[0];
      if (selected == null) return;
      if (options.includes(selected)) {
        onSelectExisting(selected);
      } else {
        onCreateNew(selected);
      }
    },
  });

  // Zag's allowCustomValue only stops the input from being reverted on
  // close - it does NOT auto-commit a typed custom value as the combobox's
  // value when Enter is pressed with nothing highlighted (confirmed against
  // combobox.machine.mjs's INPUT.ENTER transitions: selectHighlightedItem
  // is a no-op without a highlighted item). Commit it ourselves via the
  // exposed imperative API, capture-phase so this runs before Zag's own
  // Enter handling, and stop propagation so the two paths don't double-fire.
  const handleKeyDownCapture = (e: React.KeyboardEvent) => {
    if (e.key !== 'Enter' || api.highlightedValue) return;
    const trimmed = inputValue.trim();
    if (!trimmed) return;
    e.stopPropagation();
    api.setValue([trimmed]);
  };

  return (
    <Combobox.RootProvider value={api} id={id}>
      <Combobox.Control onKeyDownCapture={handleKeyDownCapture}>
        <Combobox.Input placeholder={placeholder} />
      </Combobox.Control>
      <Portal>
        <Combobox.Positioner>
          <Combobox.Content>
            <Combobox.Empty>
              {inputValue.trim() ? `Create "${inputValue.trim()}"` : 'No options'}
            </Combobox.Empty>
            {options.map((option) => (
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
