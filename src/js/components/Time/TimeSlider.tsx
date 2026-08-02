import React from 'react'
import { Slider } from '@chakra-ui/react'
import { SimpleTooltip } from '@/utils/SimpleTooltip';


function format (v) {
  return new Date(v).toUTCString();
}


export const TimeSlider = (props) => {
  const {min, max, onChange} = props;
  const [sliderValue, setSliderValue] = React.useState([min, max])
  const [showTooltip, setShowTooltip] = React.useState(false)

  return (
  <Slider.Root
    aria-label="Time range"
    value={sliderValue}
    min={min}
    max={max}
    onValueChange={({ value }) => {setSliderValue(value); onChange(value);}}
    onMouseEnter={() => setShowTooltip(true)}
    onMouseLeave={() => setShowTooltip(false)} >
      <Slider.Control>
      <Slider.Track><Slider.Range /></Slider.Track>
      <SimpleTooltip
        hasArrow
        placement='top'
        isOpen={showTooltip}
        label={`${format(sliderValue[0])}`} >
      <Slider.Thumb index={0}><Slider.HiddenInput /></Slider.Thumb>
      </SimpleTooltip>
      <SimpleTooltip
        hasArrow
        placement='top'
        isOpen={showTooltip}
        label={`${format(sliderValue[1])}`} >
      <Slider.Thumb index={1}><Slider.HiddenInput /></Slider.Thumb>
      </SimpleTooltip>
      </Slider.Control>
    </Slider.Root>
  )
}
