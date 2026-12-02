import { useQuery } from '@tanstack/react-query';
import { fetchStatus, type Folder } from './api';

function FolderCheck({ name, folder }: { name: string; folder: Folder }) {
  return (
    <li className={folder.writable ? 'ok' : 'problem'}>
      <span className="mark" aria-hidden="true">{folder.writable ? '✓' : '!'}</span>
      <span>
        {folder.writable ? `${name} are kept safely.` : `${name} cannot be kept. They will be lost when OfficeAssistant restarts.`}
        <span className="detail">{folder.path}</span>
      </span>
    </li>
  );
}

export function Welcome() {
  const status = useQuery({ queryKey: ['status'], queryFn: fetchStatus });

  return (
    <>
      <h1>Welcome</h1>
      <p className="lead">
        OfficeAssistant is your small business's own IT team for its online presence.
        It will build, try and look after your website and applications with you.
      </p>

      <section className="card" aria-live="polite">
        <h2>Ready to start</h2>
        {status.isPending && <p>Checking OfficeAssistant…</p>}
        {status.isError && <p className="problem">OfficeAssistant is not answering. Try closing and opening it again.</p>}
        {status.isSuccess && (
          <ul className="checks">
            <li className="ok">
              <span className="mark" aria-hidden="true">✓</span>
              <span>
                OfficeAssistant is running.
                <span className="detail">Version {status.data.version}, on Java {status.data.java}</span>
              </span>
            </li>
            <FolderCheck name="Your settings" folder={status.data.home} />
            <FolderCheck name="Your applications" folder={status.data.work} />
          </ul>
        )}
      </section>
    </>
  );
}
