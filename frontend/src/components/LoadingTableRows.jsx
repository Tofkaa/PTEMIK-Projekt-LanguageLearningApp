import { Placeholder } from 'react-bootstrap';

export default function LoadingTableRows({ columns, rowClassName }) {
    return Array.from({ length: 4 }, (_, row) => <tr key={row} className={rowClassName} aria-hidden="true">
        {Array.from({ length: columns }, (_, column) => <td key={column} className="py-3">
            <Placeholder xs={column === 0 ? 8 : 6} className="rounded" />
        </td>)}
    </tr>);
}
