import * as React from 'react';
import { createIcon, Icon, IconProps } from '@chakra-ui/react';
// Each by its own path: the whole package is far larger than Athens.
import IconActivity from '@tabler/icons-react/icons/IconActivity';
import IconAlignLeft from '@tabler/icons-react/icons/IconAlignLeft';
import IconArchive from '@tabler/icons-react/icons/IconArchive';
import IconArrowBackUp from '@tabler/icons-react/icons/IconArrowBackUp';
import IconArrowForwardUp from '@tabler/icons-react/icons/IconArrowForwardUp';
import IconArrowLeft from '@tabler/icons-react/icons/IconArrowLeft';
import IconArrowRight from '@tabler/icons-react/icons/IconArrowRight';
import IconArrowsDiagonal from '@tabler/icons-react/icons/IconArrowsDiagonal';
import IconBell from '@tabler/icons-react/icons/IconBell';
import IconBellOff from '@tabler/icons-react/icons/IconBellOff';
import IconBookmark from '@tabler/icons-react/icons/IconBookmark';
import IconBookmarkFilled from '@tabler/icons-react/icons/IconBookmarkFilled';
import IconBooks from '@tabler/icons-react/icons/IconBooks';
import IconBrandYoutube from '@tabler/icons-react/icons/IconBrandYoutube';
import IconCalendar from '@tabler/icons-react/icons/IconCalendar';
import IconCalendarEvent from '@tabler/icons-react/icons/IconCalendarEvent';
import IconCalendarMinus from '@tabler/icons-react/icons/IconCalendarMinus';
import IconCalendarPlus from '@tabler/icons-react/icons/IconCalendarPlus';
import IconChartBubble from '@tabler/icons-react/icons/IconChartBubble';
import IconCheck from '@tabler/icons-react/icons/IconCheck';
import IconCheckbox from '@tabler/icons-react/icons/IconCheckbox';
import IconChevronDown from '@tabler/icons-react/icons/IconChevronDown';
import IconChevronLeft from '@tabler/icons-react/icons/IconChevronLeft';
import IconChevronRight from '@tabler/icons-react/icons/IconChevronRight';
import IconChevronUp from '@tabler/icons-react/icons/IconChevronUp';
import IconCircleX from '@tabler/icons-react/icons/IconCircleX';
import IconClock from '@tabler/icons-react/icons/IconClock';
import IconCode from '@tabler/icons-react/icons/IconCode';
import IconContrast from '@tabler/icons-react/icons/IconContrast';
import IconDatabase from '@tabler/icons-react/icons/IconDatabase';
import IconDeviceLaptop from '@tabler/icons-react/icons/IconDeviceLaptop';
import IconDots from '@tabler/icons-react/icons/IconDots';
import IconDotsCircleHorizontal from '@tabler/icons-react/icons/IconDotsCircleHorizontal';
import IconFilePlus from '@tabler/icons-react/icons/IconFilePlus';
import IconFiles from '@tabler/icons-react/icons/IconFiles';
import IconFilter2 from '@tabler/icons-react/icons/IconFilter2';
import IconHelp from '@tabler/icons-react/icons/IconHelp';
import IconId from '@tabler/icons-react/icons/IconId';
import IconInbox from '@tabler/icons-react/icons/IconInbox';
import IconIndentDecrease from '@tabler/icons-react/icons/IconIndentDecrease';
import IconIndentIncrease from '@tabler/icons-react/icons/IconIndentIncrease';
import IconKey from '@tabler/icons-react/icons/IconKey';
import IconLayoutSidebarRight from '@tabler/icons-react/icons/IconLayoutSidebarRight';
import IconLayoutSidebarRightExpand from '@tabler/icons-react/icons/IconLayoutSidebarRightExpand';
import IconLink from '@tabler/icons-react/icons/IconLink';
import IconListDetails from '@tabler/icons-react/icons/IconListDetails';
import IconLock from '@tabler/icons-react/icons/IconLock';
import IconLogin2 from '@tabler/icons-react/icons/IconLogin2';
import IconLogout2 from '@tabler/icons-react/icons/IconLogout2';
import IconMenu2 from '@tabler/icons-react/icons/IconMenu2';
import IconMessageCircle from '@tabler/icons-react/icons/IconMessageCircle';
import IconMessageCircleFilled from '@tabler/icons-react/icons/IconMessageCircleFilled';
import IconMicrophone from '@tabler/icons-react/icons/IconMicrophone';
import IconMinus from '@tabler/icons-react/icons/IconMinus';
import IconNotification from '@tabler/icons-react/icons/IconNotification';
import IconMoon from '@tabler/icons-react/icons/IconMoon';
import IconPalette from '@tabler/icons-react/icons/IconPalette';
import IconParentheses from '@tabler/icons-react/icons/IconParentheses';
import IconPencil from '@tabler/icons-react/icons/IconPencil';
import IconPin from '@tabler/icons-react/icons/IconPin';
import IconPlayerPause from '@tabler/icons-react/icons/IconPlayerPause';
import IconPlayerPlay from '@tabler/icons-react/icons/IconPlayerPlay';
import IconPlayerStopFilled from '@tabler/icons-react/icons/IconPlayerStopFilled';
import IconPlus from '@tabler/icons-react/icons/IconPlus';
import IconRobot from '@tabler/icons-react/icons/IconRobot';
import IconMessageQuestion from '@tabler/icons-react/icons/IconMessageQuestion';
import IconSearch from '@tabler/icons-react/icons/IconSearch';
import IconSettings from '@tabler/icons-react/icons/IconSettings';
import IconSparkles from '@tabler/icons-react/icons/IconSparkles';
import IconSquare from '@tabler/icons-react/icons/IconSquare';
import IconTag from '@tabler/icons-react/icons/IconTag';
import IconTemplate from '@tabler/icons-react/icons/IconTemplate';
import IconToggleLeft from '@tabler/icons-react/icons/IconToggleLeft';
import IconTrash from '@tabler/icons-react/icons/IconTrash';
import IconUser from '@tabler/icons-react/icons/IconUser';
import IconUsers from '@tabler/icons-react/icons/IconUsers';
import IconX from '@tabler/icons-react/icons/IconX';

/** An icon of Tabler as one of Chakra, so that it takes style props and the size of its text. */
const icon = (Glyph: React.ElementType) =>
  React.forwardRef<SVGSVGElement, IconProps>((props, ref) => <Icon ref={ref} asChild {...props}><Glyph size="1em" /></Icon>);

export const AllPagesIcon = icon(IconFiles);
export const ArchiveIcon = icon(IconArchive);
export const InboxIcon = icon(IconInbox);
export const ArrowAngleUpLeftIcon = icon(IconArrowBackUp);
export const ArrowAngleUpRightIcon = icon(IconArrowForwardUp);
export const ArrowLeftOnBoxIcon = icon(IconLogout2);
export const ArrowRightIcon = icon(IconArrowRight);
export const ArrowRightOnBoxIcon = icon(IconLogin2);
export const BellIcon = icon(IconBell);
export const BellOffIcon = icon(IconBellOff);
export const TextIcon = icon(IconAlignLeft);
export const BlockEmbedIcon = icon(IconParentheses);
export const BookmarkIcon = icon(IconBookmark);
export const BookmarkFillIcon = icon(IconBookmarkFilled);
export const CalendarIcon = icon(IconCalendar);
export const CalendarNowIcon = icon(IconCalendarEvent);
export const CalendarTomorrowIcon = icon(IconCalendarPlus);
export const CalendarYesterdayIcon = icon(IconCalendarMinus);
export const RightSidebarIcon = icon(IconLayoutSidebarRight);
export const RightSidebarAddIcon = icon(IconLayoutSidebarRightExpand);
export const PinIcon = icon(IconPin);
export const MoonIcon = icon(IconMoon);
export const MenuIcon = icon(IconMenu2);
export const HelpIcon = icon(IconHelp);
export const ChatBubbleIcon = icon(IconMessageCircle);
export const ChatBubbleFillIcon = icon(IconMessageCircleFilled);
export const CheckmarkIcon = icon(IconCheck);
export const ChevronLeftIcon = icon(IconChevronLeft);
export const ChevronRightIcon = icon(IconChevronRight);
export const ChevronUpIcon = icon(IconChevronUp);
export const ChevronDownIcon = icon(IconChevronDown);
export const EllipsisHorizontalIcon = icon(IconDots);
export const EllipsisHorizontalCircleIcon = icon(IconDotsCircleHorizontal);
export const SettingsIcon = icon(IconSettings);
export const ContrastIcon = icon(IconContrast);
export const GraphIcon = icon(IconChartBubble);
export const TimeNowIcon = icon(IconClock);
export const TrashIcon = icon(IconTrash);
export const TemplateIcon = icon(IconTemplate);
export const SearchIcon = icon(IconSearch);
export const AskIcon = icon(IconMessageQuestion);
export const ActivityIcon = icon(IconActivity);
export const ArrowLeftIcon = icon(IconArrowLeft);
export const BooksIcon = icon(IconBooks);
export const DatabaseIcon = icon(IconDatabase);
export const DeviceIcon = icon(IconDeviceLaptop);
export const IdCardIcon = icon(IconId);
export const PaletteIcon = icon(IconPalette);
export const RobotIcon = icon(IconRobot);
export const TagIcon = icon(IconTag);
export const ToggleIcon = icon(IconToggleLeft);
export const PeopleIcon = icon(IconUsers);
export const DashIcon = icon(IconMinus);
export const XmarkIcon = icon(IconX);
export const XmarkCircleIcon = icon(IconCircleX);
export const PencilIcon = icon(IconPencil);
export const PlayIcon = icon(IconPlayerPlay);
export const PauseIcon = icon(IconPlayerPause);
export const SquareIcon = icon(IconSquare);
export const PageAddIcon = icon(IconFilePlus);
export const PersonIcon = icon(IconUser);
export const CheckboxIcon = icon(IconCheckbox);
export const HTMLEmbedIcon = icon(IconCode);
export const YoutubeIcon = icon(IconBrandYoutube);
export const KeyIcon = icon(IconKey);
export const LinkIcon = icon(IconLink);
export const LockIcon = icon(IconLock);
export const PlusIcon = icon(IconPlus);
export const ExpandIcon = icon(IconArrowsDiagonal);
export const FilterIcon = icon(IconFilter2);
export const UnreadIcon = icon(IconNotification);
export const IndentIcon = icon(IconIndentIncrease);
export const OutdentIcon = icon(IconIndentDecrease);
export const CleanUpIcon = icon(IconSparkles);
export const SummarizeIcon = icon(IconListDetails);
export const StopIcon = icon(IconPlayerStopFilled);
export const MicrophoneIcon = icon(IconMicrophone);

// The marks in front of a block. Their size is that of the bullet, which Tabler has no icon for.

export const BulletIcon = createIcon({
  displayName: 'BulletIcon',
  viewBox: '0 0 14 14',
  path: (
    <><path d="M7 8.75C7.9665 8.75 8.75 7.9665 8.75 7C8.75 6.0335 7.9665 5.25 7 5.25C6.0335 5.25 5.25 6.0335 5.25 7C5.25 7.9665 6.0335 8.75 7 8.75Z" fill="currentColor" /></>
  ),
});

export const ColonIcon = createIcon({
  displayName: 'ColonIcon',
  viewBox: '0 0 14 14',
  path: (
    <path fillRule="evenodd" clipRule="evenodd" d="M8.45835 4.08333C8.45835 4.88875 7.80544 5.54167 7.00002 5.54167C6.19461 5.54167 5.54169 4.88875 5.54169 4.08333C5.54169 3.27792 6.19461 2.625 7.00002 2.625C7.80544 2.625 8.45835 3.27792 8.45835 4.08333ZM8.45835 9.91667C8.45835 10.7221 7.80544 11.375 7.00002 11.375C6.19461 11.375 5.54169 10.7221 5.54169 9.91667C5.54169 9.11125 6.19461 8.45833 7.00002 8.45833C7.80544 8.45833 8.45835 9.11125 8.45835 9.91667Z" fill="currentColor" />

  ),
});
