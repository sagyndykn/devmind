import Markdown from "react-markdown";
import highlight from "rehype-highlight";

export default function MessageBody({text, streaming = false}: {text: string; streaming?: boolean}) {
  return <Markdown skipHtml rehypePlugins={streaming ? [] : [highlight]} components={{
    img: () => null,
    a: ({children}) => <>{children}</>,
  }}>{text}</Markdown>;
}
